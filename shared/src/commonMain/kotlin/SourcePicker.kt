package com.streamlah

import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border

import androidx.compose.ui.draw.clip

import androidx.compose.foundation.shape.CircleShape

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val languages = mapOf(
    "zh" to "中文 Chinese", "en" to "English", "ko" to "한국어 Korean", "ja" to "日本語 Japanese", "th" to "ไทย Thai", "vi" to "Tiếng Việt",
    "id" to "Indonesia", "hi" to "हिन्दी Hindi", "es" to "Español", "fr" to "Français", "ar" to "العربية", "multi" to "Multi-language", "all" to "All languages",
)

/** "zh-CN" is zh; a source that names none is other. */
fun languageOf(s: Source) = s.lang?.split('-', '_')?.firstOrNull()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "other"
fun languageName(code: String) = languages[code]?.let { tr(it) } ?: if (code == "other") tr("Other") else code.uppercase()

/** The broad kinds a person filters by; CloudStream has many more. */
val kinds = listOf(
    "Movies" to setOf("Movie", "AnimeMovie", "Documentary", "Torrent"),
    "Series" to setOf("TvSeries", "AsianDrama", "Cartoon"),
    "Anime" to setOf("Anime", "AnimeMovie", "OVA"),
    "Live" to setOf("Live"),
    "Manga" to setOf("Manga"),
    "Novels" to setOf("Novel"),
)
/**
 * The broad kinds [s] has. One whose kinds are all anime's (Anime, AnimeMovie, OVA: an anime site, an anime extension) is
 * Anime alone: its anime films don't make it a source of Movies (the owner: a website kept as Anime showed Movies too),
 * nor is it asked for TMDB's films ([seeks]).
 */
fun kindsOf(s: Source): List<String> {
    val animeOnly = s.types.isNotEmpty() && s.types.all { it in ANIME_KINDS }
    return kinds.filter { (k, t) -> s.types.any(t::contains) && !(animeOnly && k == "Movies") }.map { it.first }
}
private val ANIME_KINDS = setOf("Anime", "AnimeMovie", "OVA")
private val FILM_KINDS = setOf("Movie", "AnimeMovie", "Documentary", "Torrent")
private val WATCHED_KINDS = kinds.first { it.first == "Series" }.second + FILM_KINDS + ANIME_KINDS
/**
 * Whether [s] may have a title looked for elsewhere, a [film] or a show, by what it says it has: not a source of audiobooks, music
 * or live channels, nor one of series alone (short dramas) for a film. One that says nothing may.
 */
fun mayHave(s: Source, film: Boolean) = s.types.isEmpty() || s.types.any { it in if (film) FILM_KINDS else WATCHED_KINDS }

data class SourceGroup(val language: String?, val sources: List<Source>)

/** Grouped by language, the most common first, unless a search or one language narrows it. */
fun groupSources(all: List<Source>, query: String, kind: String?, language: String?): List<SourceGroup> {
    val q = query.trim().lowercase()
    val shown = all.filter { s -> (kind == null || kind in kindsOf(s)) && (language == null || languageOf(s) == language) && (q.isEmpty() || q in s.name.lowercase()) }
        .sortedBy { it.name.lowercase() }
    if (shown.isEmpty()) return emptyList()
    if (q.isNotEmpty() || language != null) return listOf(SourceGroup(null, shown))
    val by = shown.groupBy(::languageOf)
    return if (by.size == 1) listOf(SourceGroup(null, shown)) else by.entries.sortedByDescending { it.value.size }.map { SourceGroup(it.key, it.value) }
}

@Composable
fun SourcePill(nav: Nav, modifier: Modifier = Modifier, glass: Boolean = false) {
    val store = LocalStore.current; val type = LocalType.current
    val s = store.current ?: return
    val shape = RoundedCornerShape(22.dp)
    // On a phone it lies over the banner's picture: glass, so it reads on any art. There it says the source's name
    // for a moment and a half, when home opens or the source changes, then draws back to its logo, out of the picture's way.
    var named by remember(s.name) { mutableStateOf(true) }
    if (glass) LaunchedEffect(s.name) { kotlinx.coroutines.delay(1500); named = false }
    val open = !glass || named
    val end by animateDpAsState(if (open) (if (glass) 12.dp else 16.dp) else 8.dp, tween(if (open) 420 else 280, easing = FastOutSlowInEasing))
    Row(
        // Held for 3 seconds, where that is how the profile's private space opens: its password box.
        modifier.held(on = store.spaceWay == SpaceWay.Hold && store.space == null) { nav.spaceAsk = false }.pressable(22.dp) { nav.push(Screen.PickSource) }.then(if (glass) Modifier.glassy(shape) else Modifier.background(Ink.raised, shape)).height(44.dp).padding(start = 8.dp, end = end),
        Arrangement.Start, Alignment.CenterVertically,
    ) {
        Logo(s.iconUrl, s.name, 28.dp)
        AnimatedVisibility(
            open,
            Modifier.weight(1f, fill = false),
            enter = fadeIn(tween(300, 120)) + expandHorizontally(tween(420, easing = FastOutSlowInEasing), Alignment.Start),
            exit = fadeOut(tween(150)) + shrinkHorizontally(tween(280, easing = FastOutSlowInEasing), Alignment.Start),
        ) {
            Row(Modifier.padding(start = if (glass) 8.dp else 10.dp), Arrangement.spacedBy(if (glass) 8.dp else 10.dp), Alignment.CenterVertically) {
                Txt(s.name, type.label, Modifier.weight(1f, fill = false).widthIn(max = 220.dp))
                Icon(Icons.down, 16.dp, if (glass) Ink.ivory.copy(alpha = .7f) else Ink.mute)
            }
        }
    }
}

@Composable
fun SourcePicker(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    // The category's own: those shown in it, in the person's order; and those that could be and were taken out.
    val media = store.prefs.mediaNow
    val all = store.mediaSources
    // Without categories, every source, as it comes.
    val split = store.prefs.categories
    val hidden = if (split) store.prefs.hiddenIn(store.homeSources, media) else emptyList()
    val pinned = if (split) store.prefs.mediaOrder[media.name].orEmpty() else emptyList()
    val typed = remember { androidx.compose.foundation.text.input.TextFieldState() }
    val query = typed.text.toString()
    var kind by remember { mutableStateOf<String?>(null) }
    var language by remember { mutableStateOf<String?>(null) }
    // Those hidden here stay folded away until asked for.
    var showHidden by remember { mutableStateOf(false) }
    val codes = remember(all) { all.groupingBy(::languageOf).eachCount().entries.sortedByDescending { it.value }.map { it.key } }
    val present = remember(all) { kinds.map { it.first }.filter { k -> all.any { k in kindsOf(it) } } }
    val groups = remember(all, query, kind, language, pinned) {
        val first = if (query.isBlank() && kind == null && language == null) pinned.distinct().mapNotNull { id -> all.firstOrNull { it.id == id } } else emptyList()
        (if (first.isEmpty()) emptyList() else listOf(SourceGroup(null, first))) + groupSources(all - first.toSet(), query, kind, language)
    }
    val edge: Dp = if (wide) 56.dp else 20.dp
    val list = rememberLazyListState()
    val on = remember { FocusRequester() }
    BoxWithConstraints(Modifier.fillMaxSize().ground().clearOfTop()) {
        val columns = ((maxWidth - edge * 2) / 230.dp).toInt().coerceIn(1, 4)
        // Opens on the source in use.
        LaunchedEffect(Unit) {
            var at = 0
            for (g in groups) {
                if (g.language != null) at++
                val i = g.sources.indexOfFirst { it.id == store.current?.id }
                if (i >= 0) { list.scrollToItem((at + i / columns - 2).coerceAtLeast(0)); break }
                at += (g.sources.size + columns - 1) / columns
            }
            if (store.platform.keys) on.take()
        }
        // On a phone its top folds to the search and the chips as the list is scrolled.
        val fold = rememberTopFold()
        Column(if (wide) Modifier.fillMaxSize().padding(top = 28.dp) else Modifier.fillMaxSize().folds(fold)) {
            val search = @Composable { m: Modifier -> Field(typed, tr("Find a source"), m, ImeAction.Search) {} }
            // Which category these are for, in its colour, and how many: beneath the name.
            val about = @Composable { m: Modifier -> Row(m, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                if (split) HueTile(media.icon, media.color, 24.dp)
                Txt(if (split) media.label + "  ·  " + counted(all.size, "source") else counted(all.size, "source"), type.small, Modifier.weight(1f, fill = false), 2)
            } }
            val chips = @Composable { m: Modifier -> Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = m.mouseDrags(drag).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Chip(tr("All"), kind == null && language == null, count = all.size) { kind = null; language = null } }
                items(present) { k -> Chip(tr(k), kind == k, count = all.count { k in kindsOf(it) }) { kind = if (kind == k) null else k } }
                if (codes.size > 1) {
                    item { Box(Modifier.padding(horizontal = 4.dp, vertical = 6.dp).size(1.dp, 24.dp).background(Ink.line)) }
                    items(codes) { c -> Chip(languageName(c), language == c, count = all.count { languageOf(it) == c }) { language = if (language == c) null else c } }
                }
            } } }
            // Those found not working (as they were used, or checked), asked about together: as on Check sources.
            LaunchedEffect(Unit) { store.readChecks() }
            val broken = all.filter { x -> store.notWorking(x.id) }
            val failed = @Composable { if (broken.isNotEmpty()) {
                val said = @Composable { m: Modifier -> Row(m, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    HueTile(Icons.info, Ink.chili, if (wide) 40.dp else 34.dp)
                    Column(Modifier.weight(1f)) {
                        Txt(tr("{1} not working", counted(broken.size, "source")), type.label)
                        Txt(tr("They are left out when other sources are looked in. Remove them to keep only those that work."), type.small, Modifier.padding(top = 2.dp), 4)
                    }
                } }
                val remove = @Composable { m: Modifier -> Button(tr("Remove them"), Icons.bin, Look.Danger, m) { askRemoval(broken, store, nav) } }
                val shape = RoundedCornerShape(16.dp)
                val card = Modifier.padding(start = edge, end = edge, top = 4.dp, bottom = 6.dp).fillMaxWidth().background(Ink.chili.copy(alpha = if (Ink.light) .08f else .1f), shape)
                    .border(1.dp, Ink.chili.copy(alpha = .28f), shape).padding(12.dp)
                if (wide) Row(card, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { said(Modifier.weight(1f)); remove(Modifier) }
                else Column(card, Arrangement.spacedBy(10.dp)) { said(Modifier); remove(Modifier.fillMaxWidth()) }
            } }
            if (wide) {
                Row(Modifier.fillMaxWidth().padding(horizontal = edge), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { PageName(tr("Sources"), nav); about(Modifier.padding(start = 2.dp, top = 8.dp)) }
                    search(Modifier.width(320.dp))
                }
                chips(Modifier.padding(top = 16.dp, bottom = 8.dp)); failed()
            } else FoldingTop(fold, nav, edge, 16.dp, { Txt(tr("Sources"), type.hero, maxLines = 2) }, { about(Modifier.padding(start = edge + 2.dp, end = edge, top = 6.dp, bottom = 14.dp)) }, { search(Modifier.fillMaxWidth()) }, { chips(Modifier) }) { Spacer(Modifier.height(8.dp)); failed() }
            val twins = store.twins
            if (groups.isEmpty()) Txt(tr("No source matches."), type.body, Modifier.padding(horizontal = edge, vertical = 20.dp))
            Margins(24.dp, 64.dp) { LazyColumn(Modifier.weight(1f).fillMaxWidth().scrollBar(list), list, PaddingValues(edge, 10.dp, edge, 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (g in groups) {
                    if (g.language != null) item(key = "lang:${g.language}", contentType = 0) {
                        Row(Modifier.padding(top = 12.dp, bottom = 2.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Txt(languageName(g.language), type.row); CountPill(g.sources.size) }
                    }
                    items(g.sources.chunked(columns), key = { it[0].id }, contentType = { 1 }) { line ->
                        // Side by side, as tall as the tallest (one whose list's name goes over two lines).
                        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            for (s in line) SourceCard(s, s.id == store.current?.id, Modifier.weight(1f).fillMaxHeight().then(if (s.id == store.current?.id) Modifier.focusRequester(on) else Modifier),
                                if (s in broken) tr("Not working") else if (s.id in twins) twinSaid(s, twins[s.id].orEmpty(), store) else null, settingsOf(s, store, nav), onLong = { if (split) offerPlaces(s, media, store, nav) else offerChoices(s, store, nav) }) {
                                nav.pop(); if (s.id != store.current?.id) { nav.banner = 0; nav.opened = null; nav.lead = null; nav.stage = true; nav.homeTop++; store.choose(s) }
                                // Its check, asked for by the press: shown at once, not first a card on Home.
                                if (store.checkOf(s) != null) store.doCheck(s)
                            }
                            repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                // Taken out of this category: folded into one line until asked for (or found by a search); a touch shows one here again.
                val away = hidden.filter { query.isBlank() || query.trim().lowercase() in it.name.lowercase() }
                val unfolded = showHidden || query.isNotBlank()
                if (away.isNotEmpty()) {
                    item(key = " hidden", contentType = 0) {
                        Column(Modifier.padding(top = 18.dp, bottom = 2.dp)) {
                            Row(Modifier.pressable(10.dp) { showHidden = !showHidden }.padding(vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                                Txt(tr("Hidden here"), type.row); CountPill(away.size)
                                if (query.isBlank()) Txt(if (showHidden) tr("Hide") else tr("Show"), type.label.copy(color = Ink.pandan))
                            }
                            if (unfolded) Txt(tr("Touch one to show it here again"), type.small, Modifier.padding(top = 2.dp))
                        }
                    }
                    if (unfolded) items(away.chunked(columns), key = { " h" + it[0].id }, contentType = { 1 }) { line ->
                        Row(Modifier.graphicsLayer { alpha = .6f; compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            for (s in line) SourceCard(s, false, Modifier.weight(1f), null, null, onLong = { offerPlaces(s, media, store, nav) }) { store.showIn(s, media, true) }
                            repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                // One more, from the Add box: what it installs shows in this category too.
                if (query.isBlank()) item(key = " add", contentType = 3) {
                    Row(Modifier.padding(top = 14.dp).fillMaxWidth().pressable(16.dp) { nav.adding = Adding(if (split) media else null) }.background(Ink.raised, RoundedCornerShape(16.dp)).padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        HueTile(Icons.plus, Ink.pandan, if (wide) 40.dp else 34.dp)
                        Column(Modifier.weight(1f)) {
                            Txt(tr("Add a source"), type.label.copy(color = Ink.pandan))
                            if (split) Txt(tr("It will show in {1}", media.label), type.small, Modifier.padding(top = 2.dp))
                        }
                    }
                }
                // These sources to a friend: Share setup, with only this category ticked.
                if (split && query.isBlank() && all.isNotEmpty()) item(key = " share", contentType = 4) {
                    Row(Modifier.fillMaxWidth().pressable(16.dp) { nav.sharing = ShareFrom.Category(media); nav.push(Screen.Setting(Part.Share)) }.background(Ink.raised, RoundedCornerShape(16.dp)).padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        HueTile(Icons.link, Ink.pandan, if (wide) 40.dp else 34.dp)
                        Column(Modifier.weight(1f)) {
                            Txt(tr("Share these sources"), type.label.copy(color = Ink.pandan))
                            Txt(tr("One link with your sources for {1}", media.label), type.small, Modifier.padding(top = 2.dp), 2)
                        }
                    }
                }
                // A remote has no dots: it is told what holding OK does.
                if (store.platform.keyed && all.isNotEmpty()) item(key = " hint", contentType = 2) {
                    Txt(tr("Hold OK on a source for where it shows, its poster size and more"), type.small, Modifier.padding(top = 14.dp), 3)
                }
            } }
        }
    }
}

/** Held: where it shows (the other categories it can be in, first here, or not here), or removed as below. */
private fun offerPlaces(s: Source, here: Media, store: Store, nav: Nav) {
    val now = store.prefs.mediaOf(s)
    val others = (s.mediaCan() - here).sortedBy { it.ordinal }
    val size = store.prefs.posterSizes[s.id] ?: 100
    // In groups, each with its picture: the other categories; here; its rows and settings; removing it.
    val rows = buildList {
        for (m in others) add(HeldChoice(if (m in now) tr("Hide in {1}", m.label) else tr("Also show in {1}", m.label), SheetMark(m.icon, m.color, 0)) { store.showIn(s, m, m !in now) })
        if (here in now) {
            // Pinned: above the rest, in the order pinned. Pinned already, it can be put first among them, or unpinned.
            val pins = store.prefs.mediaOrder[here.name].orEmpty()
            if (s.id !in pins) add(HeldChoice(tr("Pin to top"), SheetMark(Icons.pin, Hue.green, 1)) { store.toTop(s, here) })
            else {
                if (pins.first() != s.id) add(HeldChoice(tr("First among pinned"), SheetMark(Icons.pin, Hue.green, 1)) { store.toTop(s, here) })
                add(HeldChoice(tr("Unpin from top"), SheetMark(Icons.pin, Hue.slate, 1)) { store.offTop(s, here) })
            }
            add(HeldChoice(tr("Hide here"), SheetMark(Icons.close, Hue.slate, 1)) { store.showIn(s, here, false) })
        } else add(HeldChoice(tr("Show it here"), SheetMark(Icons.plus, Hue.green, 1)) { store.showIn(s, here, true) })
        add(HeldChoice(tr("Poster size"), SheetMark(Icons.picture, Hue.blue, 1), if (size == 100) tr("As the others") else tr("{1}%", size)) { offerSize(s, store, nav) })
        // The one on Home now: its rows, and Live TV and Keep watching among them, dragged into order.
        if (store.current?.id == s.id) add(HeldChoice(tr("Home rows"), SheetMark(Icons.home, Hue.amber, 2)) { nav.push(Screen.Setting(Part.HomeRows)) })
        // A Stremio add-on's rows, or a group's: their order, and which show.
        s.addon?.takeIf { !s.byId }?.let { k -> add(HeldChoice(tr("Arrange rows"), SheetMark(Icons.options, Hue.amber, 2)) { nav.push(Screen.Shelves(k)) }) }
        settingsOf(s, store, nav)?.let { add(HeldChoice(tr("Its settings"), SheetMark(Icons.settings, Hue.slate, 2), run = it)) }
        siteVisit(s, store)?.let { add(HeldChoice(tr("Open the site in the app"), SheetMark(Icons.globe, Hue.blue, 2), run = it)) }
        movesOf(s, store, nav)?.let { add(HeldChoice(tr("Move its titles to another source"), SheetMark(Icons.elsewhere, Hue.violet, 2), it.first.toString(), it.second)) }
        add(HeldChoice(tr("Remove it"), SheetMark(Icons.bin, Ink.chili, 3, danger = true)) { offerRemoval(s, store, nav) })
    }
    nav.sheet = choices(s, rows)
}

/** Held, without categories: its settings where it has them, and removing it. */
private fun offerChoices(s: Source, store: Store, nav: Nav) {
    nav.sheet = choices(s, listOfNotNull(
        s.addon?.takeIf { !s.byId }?.let { k -> HeldChoice(tr("Arrange rows"), SheetMark(Icons.options, Hue.amber, 0)) { nav.push(Screen.Shelves(k)) } },
        settingsOf(s, store, nav)?.let { HeldChoice(tr("Its settings"), SheetMark(Icons.settings, Hue.slate, 0), run = it) },
        siteVisit(s, store)?.let { HeldChoice(tr("Open the site in the app"), SheetMark(Icons.globe, Hue.blue, 0), run = it) },
        movesOf(s, store, nav)?.let { HeldChoice(tr("Move its titles to another source"), SheetMark(Icons.elsewhere, Hue.violet, 0), it.first.toString(), it.second) },
        HeldChoice(tr("Remove it"), SheetMark(Icons.bin, Ink.chili, 1, danger = true)) { offerRemoval(s, store, nav) },
    ))
}

/** One of a source's choices: its words, its picture, what is set (Poster size's) at its end. */
private class HeldChoice(val label: String, val mark: SheetMark, val aside: String? = null, val run: () -> Unit)
private fun choices(s: Source, rows: List<HeldChoice>) =
    menuOf(s.name, null, rows.map { Doing(it.label, it.mark.icon, it.mark.group, value = it.aside, danger = it.mark.danger, run = it.run) }) { Logo(s.iconUrl, s.name, 56.dp) }

/** How many titles kept here are from it, and the way to move them all. */
private fun movesOf(s: Source, store: Store, nav: Nav): Pair<Int, () -> Unit>? = store.titlesFrom(setOf(s.id)).ifEmpty { null }?.let { it.size to { nav.moveTitles(store, s.name, it) } }

/** Its extension's own settings, a press away from Home, where it has them: a Mihon source's page of its own, else the extension's screen. */
private fun settingsOf(s: Source, store: Store, nav: Nav): (() -> Unit)? {
    val ext = store.saved.installed.firstOrNull { i -> i.sources.any { it.id == s.id } }?.takeIf { it.hasSettings } ?: return null
    return { if (s.manga != null || s.myo || s.vega) nav.push(Screen.SourceSettings(ext.key).also { it.source = s.id }) else store.openSettings(ext) }
}

/**
 * Its own site in the app's own browser, where it is known (issue 34): a site that wants a check passed (Cloudflare's) before
 * its pages load. What the check gave then goes with the source's requests; the one on Home loads again after.
 */
private fun siteVisit(s: Source, store: Store): (() -> Unit)? {
    if (!store.hasSite(s)) return null
    return { store.scope.launch { if (store.visitSource(s) && store.current?.id == s.id) store.showHome() } }
}

/** How big its posters are beside the others' ([Prefs.posterSizes]): a manga's smaller than a film's. */
private fun offerSize(s: Source, store: Store, nav: Nav) {
    val now = store.prefs.posterSizes[s.id] ?: 100
    nav.sheet = Sheet(tr("Poster size"), s.name, posterSizes.map { n ->
        (if (n == 100) tr("As the others") else tr("{1}%", n)) to { store.setPrefs { p -> p.copy(posterSizes = if (n == 100) p.posterSizes - s.id else p.posterSizes + (s.id to n)) } }
    }, posterSizes.indexOf(now).coerceAtLeast(0))
}

/** A website or media server taken away: a website at once, the notice putting it back; one signed in to is asked about first, as a server is: its sign-in goes with it. */
internal fun offerServerRemoval(m: MediaServer, store: Store, nav: Nav) {
    val gone = {
        val wasOn = store.current?.server == m.id
        store.removeServer(m)
        if (wasOn) { nav.banner = 0; nav.opened = null; nav.lead = null; nav.stage = true; nav.homeTop++ }
    }
    if (m.kind.web && store.websites.signedIn[m.id] != true) { gone(); store.tell(tr("{1} removed. Tap to put it back", m.shown)) { store.scope.launch { store.keepServer(m, null); store.showHome() } } }
    else nav.sheet = Sheet(tr("Remove {1}?", m.shown), m.address, listOf(tr("Keep it") to {}, tr("Remove it") to { gone(); Unit }))
}

/**
 * Held: it can be removed here, as in Settings, at once (the notice puts it back). What goes is its extension (or add-on), so
 * the other sources in it go too: that alone is asked about first.
 */
private fun offerRemoval(s: Source, store: Store, nav: Nav) {
    val ext = store.saved.installed.firstOrNull { i -> i.sources.any { it.id == s.id } }
    // A group of add-ons: only the group goes.
    s.addon?.takeIf { it.startsWith(ADDON_GROUP) }?.let { k ->
        nav.sheet = Sheet(tr("Delete {1}?", s.name), tr("Only the group goes. Its add-ons stay, each on Home on its own again."), listOf(tr("Keep it") to {}, tr("Delete it") to {
            val wasOn = store.current?.id == s.id
            store.deleteAddonGroup(k.removePrefix(ADDON_GROUP))
            if (wasOn) { nav.banner = 0; nav.opened = null; nav.lead = null; nav.stage = true; nav.homeTop++ }
        }))
        return
    }
    // A website, or one of the person's media servers: it is one of their servers. A website goes at once, the notice putting it
    // back; a server's sign-in would go with it, so that is asked first.
    s.server?.let { id -> store.saved.servers.firstOrNull { it.id == id } }?.let { m -> offerServerRemoval(m, store, nav); return }
    val addon = if (ext == null) s.addon?.let { a -> store.saved.addons.firstOrNull { it.base == a } } else null
    if (ext == null && addon == null) return
    val others = ext?.sources.orEmpty().map { it.name }.distinct().filter { it != s.name }
    val remove = {
        val wasOn = store.current?.id == s.id || ext?.sources?.any { it.id == store.current?.id } == true
        if (ext != null) store.removeExtension(ext) else if (addon != null) store.removeAddon(addon)
        // Home starts again on whichever source is now first.
        if (wasOn) { nav.banner = 0; nav.opened = null; nav.lead = null; nav.stage = true; nav.homeTop++ }
    }
    if (ext != null && others.isNotEmpty()) nav.sheet = Sheet(tr("Remove {1}?", s.name), tr("It comes in {1}, which is removed with {2}", ext.info.name, others.joinToString(", ")), listOf(tr("Keep it") to {}, tr("Remove it") to { remove(); Unit }))
    else remove()
}

/** One added from more than one list: which list this one came from, so that the one to keep can be told apart ("Added twice" where that can't be said). */
private fun twinSaid(s: Source, others: List<Installed>, store: Store): String {
    val from = listName(store, store.extensionOf(s))
    return if (from.isBlank() || others.any { listName(store, it) == from }) tr("Added twice") else tr("From {1}", from)
}

@Composable
private fun SourceCard(s: Source, on: Boolean, modifier: Modifier, /** Not working, or there twice: said in red, with a bin. */ trouble: String?, /** Its extension's settings, where it has them: a key of its own. */ settings: (() -> Unit)?, onLong: () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current; val platform = LocalStore.current.platform
    val shape = RoundedCornerShape(14.dp)
    // What holding does, as a key of its own: always on a phone; on a computer under the mouse, or where the keys are on it; a
    // remote holds OK, and is told so at the foot.
    val more = trouble == null && !platform.isTv
    val hover = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    var inside by remember { mutableStateOf(false) }
    val shown = platform.mobile || hovered || inside
    Row(
        modifier.hoverable(hover).onFocusChanged { inside = it.hasFocus }.pressable(14.dp, onLong = onLong, onClick = onClick)
            .then(if (on) Modifier.background(Brush.horizontalGradient(listOf(Ink.pandan.copy(alpha = if (Ink.light) .16f else .13f), Ink.raised)), shape).border(1.dp, Ink.pandan.copy(alpha = .4f), shape) else Modifier.background(Ink.raised, shape))
            .heightIn(min = 64.dp).padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Logo(s.iconUrl, s.name, 40.dp)
        Column(Modifier.weight(1f).padding(start = 2.dp)) {
            Txt(s.name, type.label, maxLines = 1)
            // Which list it came from can be long ("From CS Asian (test build)"): a little smaller, over two lines if it must.
            if (trouble == null && LocalStore.current.checkOf(s) != null) Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) { Icon(Icons.shield, 12.dp, Ink.pandan); Txt(tr("Needs a check"), type.small.copy(color = Ink.pandan, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), maxLines = 1) }
            else if (trouble != null) Txt(trouble, type.small.copy(color = Ink.chili, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, fontSize = type.small.fontSize * .92f, lineHeight = type.small.fontSize * 1.15f), Modifier.padding(top = 2.dp), 2)
            else kindsOf(s).takeIf { it.isNotEmpty() }?.let { Txt(it.joinToString(" · ") { k -> tr(k) }, type.small, Modifier.padding(top = 2.dp), 1) }
        }
        // The one in use: a filled mark.
        if (on) Box(Modifier.size(22.dp).background(Ink.pandan, CircleShape), Alignment.Center) { Icon(Icons.check, 13.dp, Ink.on) }
        if (settings != null) Box(Modifier.background(Ink.well, RoundedCornerShape(18.dp))) { PlayerKey(Icons.settings, tr("Its settings"), 36, Ink.ivory, settings) }
        // Removed from here as when held.
        if (trouble != null) Box(Modifier.background(Ink.well, RoundedCornerShape(18.dp))) { PlayerKey(Icons.bin, tr("Remove it"), 36, Ink.ivory, onLong) }
        // Its place kept while it is hidden, so that the name doesn't move under the mouse.
        if (more) Box(Modifier.graphicsLayer { alpha = if (shown) 1f else 0f }.background(Ink.well, RoundedCornerShape(18.dp))) { PlayerKey(Icons.dots, tr("More"), 36, Ink.ivory, onLong) }
    }
}

/** How many, in a quiet pill beside a heading. */
@Composable
private fun CountPill(n: Int) = Box(Modifier.background(Ink.ivory.copy(alpha = .08f), RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 2.dp)) {
    Txt("$n", LocalType.current.small.copy(fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), maxLines = 1)
}
