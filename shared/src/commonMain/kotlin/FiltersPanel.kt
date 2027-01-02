package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** One of Explore's filters as the panel shows it: its name, its choices (the first: none of them), and which is chosen. */
class FilterGroup(val name: String, val choices: List<Pair<String, () -> Unit>>, val chosen: Int)

/** Explore's filters, all in one panel that stays open as they are chosen ([FiltersPanel]); [groups] is read afresh as they change. */
class FilterPanel(val groups: () -> List<FilterGroup>, /** Drawn by itself in the filters' place, given its slide and what closes it (Music's sources). */ val own: (@Composable BoxScope.(Modifier, () -> Unit) -> Unit)? = null, val reset: () -> Unit)

/**
 * Explore's filters of [what] as the panel's lines, read from [seek]; [set] changes them. [language] and [country] where they are kept
 * elsewhere (Explore's page keeps them in the person's settings). [ahead]: years after this one offered too (a search finds what is coming).
 */
fun seekGroups(
    store: Store, what: Exploring, seek: Seek, set: ((Seek) -> Seek) -> Unit, ahead: Int = 0,
    language: (String?) -> Unit = { l -> set { it.copy(language = l) } }, country: (String?) -> Unit = { c -> set { it.copy(country = c) } },
    /** Whose catalog is narrowed: only by what it can be. */ from: Catalog = Catalog.own(what),
): List<FilterGroup> {
    val anime = !what.tmdb; val shorts = what == Exploring.Shorts; val manga = what == Exploring.Manga || what == Exploring.Novels
    fun <K> group(name: String, any: String, all: List<Pair<K, String>>, now: K?, put: (K?) -> Unit) =
        FilterGroup(name, listOf<Pair<String, () -> Unit>>(any to { put(null) }) + all.map { (k, label) -> label to { put(k) } }, now?.let { n -> all.indexOfFirst { it.first == n } + 1 } ?: 0)
    val kinds = (if (anime) aniGenres(store.adult) else if (shorts) shortGenres else genres.keys.toList()).filter { from.genresOf(what)?.contains(it) != false }
    val formats = when (what) { Exploring.Anime -> animeFormats; Exploring.Manga -> mangaFormats; else -> null }?.filterKeys { from.formatsOf()?.contains(it) != false }
    val topics = (if (anime) animeTopics.keys else exploreTopics.keys).filter { from.topicsOf(what)?.contains(it) != false }
    val last = store.platform.today().take(4).toInt() + ahead
    return listOfNotNull(
        group(tr("Genre"), tr("All"), kinds.map { it to tr(it) }, seek.genre) { g -> set { it.copy(genre = g) } },
        if (shorts || topics.isEmpty()) null else group(tr("Topic"), tr("Any topic"), topics.map { it to tr(it) }, seek.topic) { t -> set { it.copy(topic = t) } },
        formats?.let { f -> group(tr("Format"), tr("Any format"), f.map { (k, v) -> k to tr(v) }, seek.format) { x -> set { it.copy(format = x) } } },
        if (anime) group(tr("Status"), tr("Any status"), aniStatuses.filter { from.statusesOf()?.contains(it) != false }.map { it to tr(aniStatus(it, manga)) }, seek.status) { x -> set { it.copy(status = x) } } else null,
        if (what == Exploring.Anime) group(tr("Season"), tr("Any season"), aniSeasons.map { (k, v) -> k to tr(v) }, seek.season) { x -> set { it.copy(season = x) } } else null,
        group(tr("Year"), tr("Any"), (last downTo 1960).map { it to "$it" }, seek.year) { y -> set { it.copy(year = y) } },
        group(tr("Rating"), tr("Any"), listOf(9, 8, 7, 6, 5).map { it to tr("★ {1} and up", it) }, seek.rating) { r -> set { it.copy(rating = r) } },
        // AniList tells it by the country, and MangaBaka says; the other trackers' catalogs don't.
        if (anime) (if (from != Catalog.Baka && (what == Exploring.Novels || from.apart)) null else group(tr("Language"), tr("Any language"), aniLanguages.keys.map { it to tr(exploreLanguages.getValue(it)) }, seek.language, language))
        else group(tr("Language"), tr("Any language"), exploreLanguages.map { (c, n) -> c to tr(n) }, seek.language, language),
        if (anime) null else group(tr("Origin"), tr("Any country"), exploreCountries.keys.map { c -> c to countryShown(c) }, seek.country, country),
    )
}

/**
 * Every filter in one panel that stays open while they are chosen, the results changing behind it. A phone's: a line for each, its value
 * at its end, opened in place to its choices as tiles; a computer's and a television's: the lines on the left, the choices of the one
 * the focus is on at the right. Show results, Back or a press outside puts it away.
 */
@Composable
fun BoxScope.FiltersPanel(p: FilterPanel, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val here = nav.filters === p
    fun close() { if (nav.filters === p) { nav.filters = null; nav.closedSheet++ } }
    p.own?.let { it(slide, ::close); return }
    val groups = p.groups()
    var open by remember(p) { mutableStateOf<Int?>(if (wide) 0 else null) }
    store.platform.BackHandler(here) { if (!wide && open != null) open = null else close() }
    val first = remember { FocusRequester() }
    // The focus put on the first line as it opens doesn't open it: with a mouse it may come after another was pressed.
    var placing by remember(p) { mutableStateOf(true) }
    LaunchedEffect(p) { first.take(); placing = false }
    val any = groups.any { it.chosen > 0 }
    val round = RoundedCornerShape(14.dp)
    @Composable fun value(g: FilterGroup) = Txt(g.choices[g.chosen].first, type.small.copy(color = if (g.chosen > 0) Ink.pandan else Ink.mute, fontWeight = if (g.chosen > 0) FontWeight.Bold else FontWeight.SemiBold), maxLines = 1)
    Drawer(::close, slide, 660.dp, share = .62f, tall = .88f, fit = !wide) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 14.dp, top = if (wide) 26.dp else 2.dp, bottom = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Txt(tr("Filters"), type.title)
            if (any) Box(Modifier.pressable(14.dp) { p.reset() }.padding(horizontal = 10.dp, vertical = 6.dp)) { Txt(tr("Reset"), type.label.copy(color = Ink.mute)) }
        }
        if (wide) Row(Modifier.weight(1f).fillMaxWidth()) {
            // The filters, each with what is set; the focus on one shows its choices beside it.
            Column(Modifier.width(220.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 10.dp, top = 4.dp, bottom = 12.dp), Arrangement.spacedBy(2.dp)) {
                groups.forEachIndexed { i, g ->
                    Column(Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier).pressable(14.dp, onFocus = { if (!placing) open = i }) { open = i }
                        .background(if (open == i) Ink.raised else Color.Transparent, round).padding(horizontal = 14.dp, vertical = 11.dp), Arrangement.spacedBy(2.dp)) {
                        Txt(g.name, type.label, maxLines = 1); value(g)
                    }
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(Ink.line))
            val g = groups.getOrNull(open ?: 0)
            // Each filter's choices from their top.
            key(open) { Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 12.dp)) {
                if (g != null) { Txt(g.name, type.row, Modifier.padding(start = 4.dp, bottom = 12.dp)); Tiles(g, 3) }
            } }
        } else Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            groups.forEachIndexed { i, g ->
                val opened = open == i
                Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.lineAt(.6f)))
                Row(Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier).pressable(0.dp) { open = if (opened) null else i }
                    .background(if (opened) Ink.raisedAt(.5f) else Color.Transparent).padding(horizontal = 24.dp, vertical = 15.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Txt(g.name, type.label, Modifier.weight(1f), 1)
                    Box(Modifier.widthIn(max = 180.dp)) { value(g) }
                    Icon(Icons.down, 14.dp, Ink.mute, Modifier.rotate(if (opened) 0f else -90f))
                }
                // Chosen, the line closes again: the next filter is one press away.
                if (opened) Box(Modifier.fillMaxWidth().background(Ink.raisedAt(.5f)).padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) { Tiles(g, 3) { open = null } }
            }
        }
        Box(Modifier.fillMaxWidth().padding(16.dp)) { Button(tr("Show results"), null, Look.Primary, Modifier.fillMaxWidth()) { close() } }
    }
}

/** A filter's choices as tiles, [columns] across; the one chosen lit in the accent. */
@Composable
private fun Tiles(g: FilterGroup, columns: Int, gap: Dp = 8.dp, chose: () -> Unit = {}) {
    val type = LocalType.current; val round = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(gap)) {
        g.choices.withIndex().chunked(columns).forEach { line ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(gap)) {
                for ((i, c) in line) {
                    val on = i == g.chosen
                    Box(Modifier.weight(1f).heightIn(min = 44.dp).pressable(12.dp) { c.second(); chose() }
                        .background(if (on) Ink.pandan.copy(alpha = .14f) else Ink.raised, round).then(if (on) Modifier.border(1.dp, Ink.pandan.copy(alpha = .55f), round) else Modifier)
                        .padding(horizontal = 8.dp, vertical = 10.dp), Alignment.Center) {
                        Txt(c.first, type.small.copy(color = if (on) Ink.pandan else Ink.ivory, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium), maxLines = 2)
                    }
                }
                repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
