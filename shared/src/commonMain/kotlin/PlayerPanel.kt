package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class Panel(val word: String) { Quality("Quality"), Episodes("Episodes"), Subtitles("Subtitles"), Audio("Audio"), More("More"); val label get() = tr(word) }

/** Everything there is to choose while a video plays. */
class PanelActions(
    val onSubtitle: (Track?) -> Unit, val onOnline: (Subtitle) -> Unit, val onFile: () -> Unit, val onAudio: (Track) -> Unit, val onDelay: (Long) -> Unit,
    val onStream: (Int) -> Unit, val onSoftware: () -> Unit, val onEpisode: (Int) -> Unit, val onElsewhere: () -> Unit, val onFloat: () -> Unit, val onMore: () -> Unit,
)

@Composable
fun PlayerPanel(
    tab: Panel, onTab: (Panel) -> Unit, s: Screen.Play, player: Player, looking: Boolean, more: Boolean, streams: Streams?, pick: Int, software: Boolean, delayMs: Long, match: Match?, film: Boolean,
    act: PanelActions, modifier: Modifier,
) {
    val store = LocalStore.current; val prefs = store.prefs
    val others by produceState(false) { value = store.platform.players().isNotEmpty() }
    val head = remember { FocusRequester() }
    var finding by remember { mutableStateOf(false) }
    store.platform.BackHandler(finding) { finding = false; }
    val tabs = Panel.entries.filter { it != Panel.Episodes || s.episodes.size > 1 }
    LaunchedEffect(Unit) { head.take() }
    Column(modifier.background(Ink.base, if (LocalWide.current) androidx.compose.ui.graphics.RectangleShape else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).pointerInput(Unit) { detectTapGestures { } }.then(if (LocalWide.current) Modifier.clearOfTop() else Modifier).padding(top = 22.dp).keepsFocus()) {
        Margins(24.dp, 24.dp) { LazyRow(Modifier.focusProperties { onEnter = { head.requestFocus() } }.focusGroup(), rememberLazyListState(tabs.indexOf(tab).coerceAtLeast(0)), PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(tabs) { t -> Chip(t.label, t == tab, (if (t == tab) Modifier.focusRequester(head) else Modifier).onFocusChanged {
                // On a remote the tab under the focus is the one that shows.
                if (it.isFocused && store.platform.keys && t != tab) { finding = false; onTab(t) }
            }) { finding = false; onTab(t) } }
        } }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                Panel.Subtitles -> if (finding) FindOnline(s, match, film, { finding = false }, act) else Subtitles(player, delayMs, act) { finding = true }
                Panel.Audio -> Rows {
                    if (player.audioTracks.isEmpty()) note(tr("This stream has no separate sound tracks."))
                    items(player.audioTracks, key = { it.id }) { t -> Pick(t.label, t.on) { act.onAudio(t) } }
                    title(tr("For every video"))
                    item { NumberDial(tr("Volume"), prefs.volume, 100..200, 10, { if (it == 100) tr("Normal") else "$it%" }) { v -> store.setPrefs { it.copy(volume = v) } } }
                    item { Pick(tr("Volume levelling"), prefs.boost, value = if (prefs.boost) tr("On") else tr("Off"), note = tr("Quiet speech louder, loud scenes softer")) { store.setPrefs { it.copy(boost = !it.boost) } } }
                }
                Panel.Quality -> Rows {
                    if (player.heights.isNotEmpty()) {
                        title(tr("Size"))
                        item { Pick(tr("By itself"), player.chosenHeight == 0) { player.selectHeight(0) } }
                        items(player.heights) { h -> Pick("${h}p", player.chosenHeight == h) { player.selectHeight(h) } }
                    }
                    title(tr("Streams"))
                    val links = streams?.links.orEmpty()
                    items(links.size) { i -> Pick(links[i].name, i == pick, value = links[i].quality.takeIf { it > 0 }?.let { "${it}p" }) { act.onStream(i) } }
                    if (looking) item { Pick(store.asking ?: tr("Looking in other sources"), false) {} }
                    else if (more && streams != null) item { Pick(tr("Look in other sources"), false, note = tr("These are its own"), onClick = act.onMore) }
                }
                Panel.Episodes -> Episodes(s, act)
                Panel.More -> Rows {
                    item { Dial(tr("Speed"), listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f), player.speed, { v -> if (v == 1f) tr("Normal") else "${v.toString().removeSuffix(".0")}x" }) { player.changeSpeed(it) } }
                    item { Dial(tr("Picture"), Fit.entries, prefs.fit, { it.label }) { f -> store.setPrefs { it.copy(fit = f) } } }
                    item { Pick(tr("Software decoding"), software, value = if (software) tr("On") else tr("Off"), onClick = act.onSoftware) }
                    item { Pick(tr("Offer to skip intro and credits"), prefs.skips, value = if (prefs.skips) tr("On") else tr("Off")) { store.setPrefs { it.copy(skips = !it.skips) } } }
                    // An opening is about this long, for when nobody has marked it.
                    item { Pick(tr("Play the next episode by itself"), prefs.autoNext, value = if (prefs.autoNext) tr("On") else tr("Off")) { store.setPrefs { it.copy(autoNext = !it.autoNext) } } }
                    if (store.platform.canFloat) item { Pick(tr("Picture in picture"), false, onClick = act.onFloat) }
                    if (others) item { Pick(tr("Play in another app"), false, onClick = act.onElsewhere) }
                }
            }
        }
    }
}

@Composable
private fun Subtitles(player: Player, delayMs: Long, act: PanelActions, onFind: () -> Unit) {
    val store = LocalStore.current; val prefs = store.prefs
    Rows {
        if (player.subtitleTracks.all { it.maybe }) note(tr("This stream brings none of its own. Any you can see are part of the picture and can't be turned off."))
        if (player.subtitleTracks.isNotEmpty()) {
            item { Pick(tr("Off"), player.subtitleTracks.none { it.on }) { act.onSubtitle(null) } }
            // The language that is set comes first, then the others as the source has them, and last those it doesn't name.
            val (unnamed, rest) = player.subtitleTracks.partition { it.unnamed }
            val mine = rest.filter { choose(listOf(it), prefs.subtitleLang, or = false) != null }
            fun rows(tracks: List<Track>) = items(tracks, key = { it.id }) { t ->
                Pick(t.label, t.on && t.id !in player.deadSubtitles, note = if (t.id in player.deadSubtitles) tr("Didn't load") else if (t.maybe) tr("Often empty") else null) { act.onSubtitle(t) }
            }
            rows(mine + (rest - mine.toSet()))
            if (unnamed.isNotEmpty()) { title(tr("Language not given by the source")); rows(unnamed) }
        }
        title(tr("Add"))
        item { Pick(tr("Find online"), false, onClick = onFind) }
        item { Pick(tr("Load a file"), false, onClick = act.onFile) }
        if (player.subtitleTracks.isNotEmpty()) {
            title(tr("Text"))
            item { Dial(tr("Timing"), if (delayMs == 0L) tr("As made") else "${if (delayMs > 0) "+" else "−"}${kotlin.math.abs(delayMs) / 1000}.${kotlin.math.abs(delayMs) % 1000 / 100} s", less = { act.onDelay(delayMs - 100) }) { act.onDelay(delayMs + 100) } }
            textLook(prefs, store)
        }
    }
}

/** First which title it is (asked once, then kept), then its subtitles for this episode. */
@Composable
private fun FindOnline(s: Screen.Play, known: Match?, film: Boolean, onBack: () -> Unit, act: PanelActions) {
    val store = LocalStore.current
    val e = s.episodes[s.index]
    val name = remember { androidx.compose.foundation.text.input.TextFieldState(lookupName(s.title.name)) }
    var match by remember { mutableStateOf(known) }
    var choices by remember { mutableStateOf<List<Match>?>(null) }
    var subs by remember { mutableStateOf<List<Subtitle>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var asked by remember { mutableIntStateOf(0) }
    var season by remember { mutableIntStateOf(e.season ?: 1) }
    var number by remember { mutableIntStateOf(e.number ?: 1) }
    val first = remember { FocusRequester() }
    var fetching by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(asked, match) {
        if (match != null) return@LaunchedEffect
        failed = false; choices = null
        // As the source names it: it may be sure by itself.
        if (asked == 0) { store.idsOf(s.title, store.known(s.title), film); store.found(s.title)?.let { match = it; return@LaunchedEffect } }
        try { choices = store.matches(name.text.toString().trim(), film) } catch (x: CancellationException) { throw x } catch (_: Throwable) { failed = true }
    }
    LaunchedEffect(match, season, number, asked) {
        val m = match ?: return@LaunchedEffect
        failed = false; subs = null
        kotlinx.coroutines.delay(300)
        try { subs = store.onlineSubtitles(m, season, number) } catch (x: CancellationException) { throw x } catch (_: Throwable) { failed = true }
    }
    LaunchedEffect(match == null) { first.take() }
    Rows {
        item { Pick(tr("Back to subtitles"), false, modifier = Modifier.focusRequester(first), onClick = onBack) }
        val m = match
        if (m == null) {
            title(tr("Which title is it?"))
            item { Field(name, tr("Title"), Modifier.fillMaxWidth()) { asked++ } }
            item { Pick(tr("Search"), false) { asked++ } }
            when {
                failed -> note(tr("Couldn't reach the title list. Try again in a moment."))
                choices == null -> item { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { Busy() } }
                choices!!.isEmpty() -> note(tr("No title by that name. Try its English name."))
                else -> items(choices!!, key = { it.imdb }) { c -> Pick(c.name, false, note = listOfNotNull(if (c.film) tr("Film") else tr("Series"), c.year).joinToString("  ·  ")) { store.setMatch(s.title, c); match = c } }
            }
        } else {
            item { Pick(m.name.ifEmpty { s.title.name }, false, note = tr("Not this one? Choose another title")) { match = null } }
            if (!m.film) {
                item { NumberDial(tr("Season"), season, 1..999, 1, { "$it" }) { season = it } }
                item { NumberDial(tr("Episode"), number, 1..9999, 1, { "$it" }) { number = it } }
            }
            when {
                failed -> item { Pick(tr("Couldn't reach OpenSubtitles. Try again"), false) { asked++ } }
                subs == null -> item { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { Busy() } }
                subs!!.isEmpty() -> note(tr("None for this episode. The season or number may be counted differently there."))
                else -> items(subs!!, key = { it.url }) { o -> Pick(o.lang, false, value = if (fetching == o.url) tr("Fetching") else null, note = o.note) {
                    if (fetching == null) scope.launch {
                        fetching = o.url
                        try { act.onOnline(store.services.fetch(o, season.takeIf { !m.film }, number.takeIf { !m.film })) } catch (x: CancellationException) { if (x is kotlinx.coroutines.TimeoutCancellationException) store.notice = tr("It didn't answer") else throw x } catch (x: Throwable) { store.notice = x.message ?: tr("That one couldn't be fetched") } finally { fetching = null }
                    }
                } }
            }
        }
    }
}

@Composable
private fun Episodes(s: Screen.Play, act: PanelActions) {
    val index = s.index
    val pages = remember(s.episodes) { pagesOf(s.episodes.indices.toList(), 50) }
    var page by remember(pages) { mutableIntStateOf(pages.indexOfFirst { index in it }.coerceAtLeast(0)) }
    val state = rememberLazyListState()
    // Opens at the episode that plays.
    LaunchedEffect(page) { state.scrollToItem((pages[page].indexOf(index) - 1).coerceAtLeast(0)) }
    Column {
        if (pages.size > 1) Margins(24.dp, 24.dp) { LazyRow(Modifier.padding(top = 12.dp).focusGroup(), rememberLazyListState(page), PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(pages.size) { i -> Chip(rangeLabel(pages[i].map { s.episodes[it] }, pages[i].first()), i == page) { page = i } }
        } }
        Margins(24.dp, 24.dp) { LazyColumn(Modifier.weight(1f).padding(top = 8.dp), state, PaddingValues(24.dp, 8.dp, 24.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(pages[page].size) { k -> val i = pages[page][k]; Pick(s.episodes[i].full(), i == index) { act.onEpisode(i) } }
        } }
    }
}

@Composable
private fun Rows(content: LazyListScope.() -> Unit) =
    Margins(24.dp, 40.dp) { LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp), contentPadding = PaddingValues(24.dp, 8.dp, 24.dp, 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content) }

private fun LazyListScope.title(text: String) = item { Txt(text, LocalType.current.small, Modifier.padding(top = 10.dp)) }
private fun LazyListScope.note(text: String) = item { Txt(text, LocalType.current.body, Modifier.padding(vertical = 6.dp), 3) }

@Composable
fun Pick(text: String, on: Boolean, value: String? = null, note: String? = null, modifier: Modifier = Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) {
    val type = LocalType.current
    Row(modifier.fillMaxWidth().pressable(14.dp, onClick = onClick).background(if (on && value == null) Ink.line else Ink.raised, RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Txt(text, type.label); if (note != null) Txt(note, type.small, Modifier.padding(top = 2.dp), if (LocalWide.current) 1 else 3) }
        if (value != null) Txt(value, type.small.copy(color = if (on) Ink.pandan else Ink.mute))
        else if (on) Icon(Icons.check, 16.dp, Ink.pandan)
        if (icon != null) Icon(icon, 18.dp, Ink.mute)
    }
}

/** One line for a thing with steps: left and right change it on a remote, its arrows on a touch screen. */
@Composable
fun Dial(name: String, value: String, note: String? = null, modifier: Modifier = Modifier, less: () -> Unit, more: () -> Unit) {
    val type = LocalType.current
    val back by rememberUpdatedState(less); val on by rememberUpdatedState(more)
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    Row(
        modifier.fillMaxWidth().onPreviewKeyEvent { e ->
            if (e.key != Key.DirectionLeft && e.key != Key.DirectionRight) false
            else { if (e.type == KeyEventType.KeyDown) { if ((e.key == Key.DirectionLeft) != (rtl)) back() else on() }; true }
        }.pressable(14.dp) { on() }.background(Ink.raised, RoundedCornerShape(14.dp)).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) { Txt(name, type.label); if (note != null) Txt(note, type.small, Modifier.padding(top = 2.dp), 2) }
        Box(Modifier.size(34.dp, 40.dp).pointerInput(Unit) { detectTapGestures { back() } }, Alignment.Center) { Icon(Icons.back, 15.dp, Ink.mute) }
        Txt(value, type.small.copy(color = Ink.ivory, textAlign = TextAlign.Center), Modifier.widthIn(min = 62.dp, max = 130.dp))
        Box(Modifier.size(34.dp, 40.dp).pointerInput(Unit) { detectTapGestures { on() } }, Alignment.Center) { Icon(Icons.forward, 15.dp, Ink.mute) }
    }
}

/** A dial over a few named things; it stops at either end. */
@Composable
fun <T> Dial(name: String, all: List<T>, now: T, label: (T) -> String, note: String? = null, modifier: Modifier = Modifier, set: (T) -> Unit) {
    val at = all.indexOf(now).coerceAtLeast(0)
    Dial(name, label(now), note, modifier, { if (at > 0) set(all[at - 1]) }) { if (at < all.lastIndex) set(all[at + 1]) }
}

@Composable
fun NumberDial(name: String, now: Int, range: IntRange, by: Int, label: (Int) -> String = { "$it%" }, modifier: Modifier = Modifier, set: (Int) -> Unit) =
    Dial(name, label(now), null, modifier, { set((now - by).coerceIn(range)) }) { set((now + by).coerceIn(range)) }
