package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.*

// What the phone's remote chooses from, as the player's own panel has it: the episodes as a list, cards or numbers, and
// Subtitle 1 and Subtitle 2. The screen tells of its episodes a page at a time, when a phone asks.

/** The pages of a player's episodes, by their places: of several seasons, one at a time (the last, of what has no season); a long one, or one season, 50 at a time. */
fun episodePages(all: List<Episode>): List<List<Int>> {
    val seasons = all.map { it.season }.distinct()
    return if (seasons.size <= 1) pagesOf(all.indices.toList(), 50)
    else seasons.sortedBy { it ?: Int.MAX_VALUE }.flatMap { n -> pagesOf(all.indices.filter { all[it].season == n }, 50) }
}
/** A page's name: its [range] of numbers, or of [several] seasons its own, with the range where the season has more pages than one. */
fun episodePageName(several: Boolean, season: Int?, range: String, parted: Boolean): String {
    if (!several) return range
    val name = if (season == null) tr("Other") else tr("Season {1}", season)
    return if (parted) "$name  ·  $range" else name
}

/** An episode as a screen tells a phone of it. [at]: its place among all. */
class RemoteEpisode(val at: Int, val number: String?, val season: Int?, val name: String?, val picture: String?, val plot: String?, val score: EpisodeScore?, val kind: EpisodeKind?, val seen: Float)
class RemotePages(val title: String, val page: Int, val several: Boolean, val pages: List<Triple<Int?, String, Boolean>>, val stand: String?, val list: List<RemoteEpisode>)

private const val MOST_SAID = 30_000
/** The [page] of [s]'s episodes for a phone, as this screen knows them; what they are about is shortened, or left out, where it would be too much for one message. */
fun Store.remoteEpisodes(s: Screen.Play, pages: List<List<Int>>, page: Int): JsonObject {
    val looks = looks(s.title); val marks = marks(s.title); val all = s.episodes
    fun web(u: String?) = u?.takeIf { it.startsWith("http") && it.length < 400 }
    fun said(plot: Int) = buildJsonObject {
        put("t", "eps"); put("title", s.title.name); put("p", page); put("several", all.map { it.season }.distinct().size > 1)
        web(s.art ?: s.title.poster)?.let { put("stand", it) }
        putJsonArray("pages") { for (p in pages) add(buildJsonObject {
            val n = all[p.first()].season; n?.let { put("s", it) }; put("r", rangeLabel(p.map { all[it] }, p.first())); if (pages.count { all[it.first()].season == n } > 1) put("parted", true)
        }) }
        putJsonArray("list") { for (i in pages[page]) { val e = all[i]; val look = looks?.of(e); add(buildJsonObject {
            put("i", i); shownNumber(e)?.let { put("n", it.take(12)) }; e.season?.let { put("s", it) }
            (lookTitle(s.title, e, look) ?: e.label.takeIf { shownNumber(e) == null })?.let { put("name", it.take(80)) }
            web(look?.picture)?.let { put("pic", it) }
            if (plot > 0) episodePlot(s.title, e)?.let { put("plot", if (it.length > plot) it.take(plot).trimEnd() + "…" else it) }
            episodeScore(s.title, e)?.let { put("score", it.score); put("by", it.by.name) }
            episodeKind(s.title, e)?.let { put("kind", it.name) }
            marks[e.id]?.takeIf { it > 0f }?.let { put("seen", kotlin.math.round(it * 100) / 100.0) }
        }) } }
    }
    for (n in intArrayOf(160, 70)) said(n).let { if (it.toString().encodeToByteArray().size <= MOST_SAID) return it }
    return said(0)
}
fun remotePagesOf(o: JsonObject) = RemotePages(o.word("title").orEmpty(), o.longOf("p")?.toInt() ?: 0, o.isOn("several"),
    (o["pages"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { Triple(it.longOf("s")?.toInt(), it.word("r").orEmpty(), it.isOn("parted")) }, o.word("stand"),
    (o["list"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { e -> RemoteEpisode(e.longOf("i")?.toInt() ?: return@mapNotNull null, e.word("n"), e.longOf("s")?.toInt(), e.word("name"), e.word("pic"), e.word("plot"),
        e.real("score")?.let { s -> Rater.entries.firstOrNull { it.name == e.word("by") }?.let { EpisodeScore(s, it) } }, EpisodeKind.entries.firstOrNull { it.name == e.word("kind") }, e.real("seen")?.toFloat() ?: 0f) })

private val layouts = listOf(EpisodeLayout.List, EpisodeLayout.Cards, EpisodeLayout.Numbers)

/** The episodes of what plays there: a list, cards or numbers, as the person has every show's laid out; one touched plays there. */
@Composable
internal fun BoxScope.RemoteEpisodes(l: RemoteLive, slide: Modifier, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val r = store.remote
    LaunchedEffect(l.key, l.title) { r.askEpisodes(-1) }
    val now = l.play?.longOf("i")?.toInt() ?: 0
    // Until it has said more, those it told of with what plays, by their names.
    val from = l.play?.longOf("from")?.toInt() ?: 0
    val told = r.episodes?.takeIf { it.title == l.title && it.list.isNotEmpty() }
    val list = told?.list ?: remember(l.title, l.words("eps")) { l.words("eps").mapIndexed { i, n -> RemoteEpisode(from + i, null, null, n, null, null, null, null, 0f) } }
    val numbered = told == null || told.list.all { it.number != null }
    // Automatic: numbers where they have nothing else to show, as a title's page has it.
    val layout = when (val x = store.prefs.posters.episodes) {
        EpisodeLayout.Automatic -> if (told != null && numbered && told.list.size > 12 && told.list.none { it.picture != null || it.name != null }) EpisodeLayout.Numbers else EpisodeLayout.List
        EpisodeLayout.Numbers -> if (numbered) x else EpisodeLayout.List
        else -> x
    }
    fun go(e: RemoteEpisode) { if (e.at != now) r.say("go") { put("i", e.at) }; onClose() }
    store.platform.BackHandler(true, onClose)
    Drawer(onClose, slide, 460.dp, tall = .86f, ground = Ink.base, modifier = Modifier.takesArrows().semantics { testTag = "remote-episodes" }) {
        Txt(tr("Episodes"), type.title, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 6.dp))
        SlidingChoice(layouts.map { it.label }, layouts.indexOf(layout), Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp), fill = true) { i -> store.setPrefs { it.copy(posters = it.posters.copy(episodes = layouts[i])) } }
        if (told != null && told.pages.size > 1) { val row = rememberLazyListState(told.page); LazyRow(Modifier.focusGroup(), row, PaddingValues(horizontal = 18.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(told.pages.size) { i -> val (season, range, parted) = told.pages[i]; Chip(episodePageName(told.several, season, range, parted), i == told.page) { if (i != told.page) r.askEpisodes(i) } }
        } }
        val here = list.indexOfFirst { it.at == now }
        // Opens at the one that plays, on each page.
        key(told?.title, told?.page, layout) { when (layout) {
            EpisodeLayout.Numbers -> { val grid = rememberLazyGridState((here - 10).coerceAtLeast(0)); LazyVerticalGrid(GridCells.Fixed(5), Modifier.weight(1f), grid, PaddingValues(18.dp, 8.dp, 18.dp, 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list.size, { list[it].at }) { i -> Numbered(list[i], list[i].at == now) { go(list[i]) } } } }
            EpisodeLayout.Cards -> { val row = rememberLazyListState(here.coerceAtLeast(0)); LazyRow(Modifier.focusGroup(), row, PaddingValues(18.dp, 10.dp, 18.dp, 26.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(list.size, { list[it].at }) { i -> Card(list[i], told?.stand, list[i].at == now) { go(list[i]) } } } }
            else -> { val col = rememberLazyListState((here - 1).coerceAtLeast(0)); LazyColumn(Modifier.weight(1f).scrollBar(col), col, PaddingValues(18.dp, 8.dp, 18.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val pictured = list.any { it.picture != null }
                items(list.size, { list[it].at }) { i -> Lined(list[i], pictured, told?.stand, list[i].at == now) { go(list[i]) } } } }
        } }
    }
}

/** "Episode 5", or its name where it has no number. */
private fun RemoteEpisode.called() = name ?: number?.let { tr("Episode {1}", it) }.orEmpty()
/** Not seen, and spoilers are hidden on this phone. */
@Composable private fun RemoteEpisode.hidden(on: Boolean) = LocalStore.current.prefs.spoilers && !on && seen < 1f

@Composable
private fun Still(e: RemoteEpisode, stand: String?, w: Dp, h: Dp, hidden: Boolean) = Box(Modifier.size(w, h).background(Color(0xFF1E2027)), Alignment.Center) {
    val light = LocalStore.current.light; val url = e.picture ?: stand
    // The show's own, dimmed, so it isn't taken for the episode's.
    if (url != null && !(hidden && light && e.picture != null)) coil3.compose.AsyncImage(url, null, Modifier.fillMaxSize().then(if (e.picture == null) Modifier.alpha(.4f) else if (hidden) Modifier.blur(16.dp) else Modifier), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    if (e.picture == null) Icon(Icons.play, 18.dp, Color(0xFFF5F1E8).copy(alpha = .6f))
}

@Composable
private fun Lined(e: RemoteEpisode, pictured: Boolean, stand: String?, on: Boolean, onClick: () -> Unit) {
    val type = LocalType.current; val hidden = e.hidden(on)
    Row(Modifier.fillMaxWidth().pressable(14.dp, onClick = onClick).background(if (on) Ink.line else Ink.raised, RoundedCornerShape(14.dp)).semantics { selected = on }.padding(if (pictured) 8.dp else 15.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (pictured) Box(Modifier.clip(RoundedCornerShape(10.dp))) { Still(e, stand, 112.dp, 63.dp, hidden) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            val named = e.name != null && e.number != null && !hidden
            if (named) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(if (e.season != null && e.season > 0) "S${e.season} E${e.number}" else "E${e.number}", type.small.copy(color = if (on) Ink.pandan else Ink.mute)); e.score?.let { EpisodeScoreTag(it) }; e.kind?.let { EpisodeKindPill(it) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(if (hidden && e.number != null) tr("Episode {1}", e.number) else e.called(), type.label.copy(color = if (on) Ink.pandan else Ink.ivory), Modifier.weight(1f, false), 2)
                if (!named) { e.score?.let { EpisodeScoreTag(it) }; e.kind?.let { EpisodeKindPill(it) } } }
            e.plot?.let { EpisodePlot(it, hidden, 2) }
        }
        if (on) Icon(Icons.play, 16.dp, Ink.pandan) else if (e.seen >= 1f) Icon(Icons.check, 14.dp, Ink.mute)
    }
}

@Composable
private fun Card(e: RemoteEpisode, stand: String?, on: Boolean, onClick: () -> Unit) {
    val type = LocalType.current; val hidden = e.hidden(on); val shape = RoundedCornerShape(14.dp); val white = Color(0xFFF5F1E8); val dark = Color(0xFF0B0C0F); val light = LocalStore.current.light
    Box(Modifier.size(292.dp, 182.dp).pressable(14.dp, onClick = onClick).clip(shape).semantics { selected = on }) {
        Still(e, stand, 292.dp, 182.dp, hidden)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to dark.copy(alpha = 0f), .3f to dark.copy(alpha = .12f), 1f to dark.copy(alpha = .94f))))
        if (on) Box(Modifier.padding(10.dp).size(34.dp).background(Ink.pandan, CircleShape), Alignment.Center) { Icon(Icons.play, 16.dp, Ink.on) }
        else if (e.seen >= 1f) Box(Modifier.padding(10.dp).size(26.dp).background(dark.copy(alpha = .7f), CircleShape), Alignment.Center) { Icon(Icons.check, 14.dp, white) }
        Column(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 14.dp, bottom = 13.dp), Arrangement.spacedBy(3.dp)) {
            val named = e.name != null && e.number != null && !hidden
            if (named || e.score != null || e.kind != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (named) Txt(tr("Episode {1}", e.number!!), type.small.copy(color = white.copy(alpha = .82f)), Modifier.weight(1f, false)); e.score?.let { EpisodeScoreTag(it, dark = true) }; e.kind?.let { EpisodeKindPill(it, dark = true) } }
            Txt(if (hidden && e.number != null) tr("Episode {1}", e.number) else e.called(), type.label.copy(color = white), maxLines = if (e.plot == null) 2 else 1)
            if (e.plot != null && !(hidden && light)) Txt(e.plot, type.small.copy(color = white.copy(alpha = .75f), fontSize = 11.5.sp, lineHeight = 15.5.sp), if (hidden) Modifier.blur(5.dp) else Modifier, 2)
        }
        if (on) Box(Modifier.fillMaxSize().border(2.5.dp, Ink.pandan, shape))
    }
}

@Composable
private fun Numbered(e: RemoteEpisode, on: Boolean, onClick: () -> Unit) {
    val n = e.number ?: "${e.at + 1}"; val said = tr("Episode {1}", n)
    Box(Modifier.pressable(14.dp, onClick = onClick).fillMaxWidth().height(50.dp).background(if (on) Ink.pandan else Ink.raised, RoundedCornerShape(14.dp)).semantics { contentDescription = said; selected = on }, Alignment.Center) {
        Txt(n, LocalType.current.row.copy(color = if (on) Ink.on else if (e.seen >= 1f) Ink.mute else Ink.ivory))
        if (e.seen >= 1f && !on) Icon(Icons.check, 12.dp, Ink.pandan, Modifier.align(Alignment.TopEnd).padding(5.dp))
    }
}

/** Subtitles there, as the player has them: Subtitle 1 on top, Subtitle 2 under it, each opening its own page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BoxScope.RemoteSubtitles(l: RemoteLive, slide: Modifier, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val r = store.remote; val prefs = store.prefs
    var page by remember { mutableStateOf<SubPage?>(null) }; var into by remember { mutableStateOf<String?>(null) }
    val one = l.tracks("subs"); val two = l.tracks("subs2"); val first = one.firstOrNull { it.third }?.second
    // Said by its name, one of the list or not (a translation).
    val second = l.play?.word("sub2"); val going = l.play?.real("into")?.toFloat(); val wrong = l.play?.word("said")
    val by = l.play?.word("by")
    fun back() { if (page == SubPage.Languages) page = SubPage.Two else if (page != null) page = null else onClose() }
    store.platform.BackHandler(true, ::back)
    val top = remember { FocusRequester() }
    var others by remember(page) { mutableStateOf(false) }
    // As the player's own lists: those this person reads, the others folded away.
    Drawer(onClose, slide, 460.dp, tall = .86f, fit = page == null, ground = Ink.base, modifier = Modifier.takesArrows().semantics { testTag = "remote-subtitles" }) {
        when (page) {
            SubPage.One -> { BackLine(tr("Subtitle 1"), top, ::back); Rows(Modifier.weight(1f)) {
                line("off") { Pick(tr("Off"), first == null, lead = { ChoiceDot(first == null) }, trail = {}) { r.say("sub") { put("id", "") }; page = null } }
                fun LazyListScope.tracks(all: List<Triple<String, String, Boolean>>) = lines(all, { "one " + it.first }) { t -> Pick(t.second, t.third, lead = { ChoiceDot(t.third) }, trail = {}) { r.say("sub") { put("id", t.first) }; page = null } }
                val (other, read) = one.partition { foreign(prefs, it.second) }
                tracks(read); folding(other, { it.third }, others, { others = !others }) { tracks(it) }
            } }
            SubPage.Languages -> AllTongues(::back) { into = it; page = SubPage.Two }
            SubPage.Two, SubPage.Translate -> { BackLine(tr("Subtitle 2"), top, ::back); Rows(Modifier.weight(1f)) {
                note(tr("Shown underneath Subtitle 1, so two people can each read their own language."))
                line("off") { Pick(tr("Off"), second == null, lead = { ChoiceDot(second == null) }, trail = {}) { r.say("sub2") { put("id", "") }; page = null } }
                fun LazyListScope.tracks(all: List<Triple<String, String, Boolean>>) = lines(all, { "two " + it.first }) { t ->
                    // What Subtitle 1 shows is there, but not to be picked again.
                    if (!t.third && t.second == first) Pick(t.second, false, note = tr("Already Subtitle 1"), lead = { ChoiceDot(false) }, trail = {}) {}
                    else Pick(t.second, t.third, lead = { ChoiceDot(t.third) }, trail = {}) { r.say("sub2") { put("id", t.first) }; page = null }
                }
                val (other, read) = two.partition { foreign(prefs, it.second) }
                tracks(read); folding(other, { it.third }, others, { others = !others }) { tracks(it) }
                if (by != null) {
                    heading(tr("Not in the list?"))
                    if (first == null) note(tr("Turn on Subtitle 1 first: it is what is translated."))
                    else item("into") { Column(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp)).padding(14.dp), Arrangement.spacedBy(10.dp)) {
                        val hand = tonguesAtHand(prefs, spokenIn(first)?.let(::tongueFor)); val to = into ?: hand.firstOrNull() ?: "en"
                        Txt(tr("From {1} (Subtitle 1)", first), settingNote(type))
                        FlowRow(Modifier.focusGroup(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                            for (c in if (to in hand) hand else listOf(to) + hand.dropLast(1)) Chip(tongueName(c), c == to) { into = c }
                            Chip(tr("More languages…"), false) { page = SubPage.Languages }
                        }
                        if (going != null) Progressing(going) else Button(tr("Translate into {1}", tongueName(to)), look = Look.Primary, modifier = Modifier.fillMaxWidth()) { r.say("into") { put("to", to) }; page = null }
                        Txt(tr("The lines of Subtitle 1 are sent to {1}. It takes a few seconds, and is kept for next time.", by), settingNote(type), maxLines = 4)
                    } }
                }
            } }
            null -> { Txt(tr("Subtitles"), type.title, Modifier.padding(horizontal = 20.dp)); Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 22.dp)) {
                SubBox(1, tr("Subtitle 1"), tr("On top"), first ?: if (one.isEmpty()) tr("None") else tr("Off"), { page = SubPage.One }) {}
                SubBox(2, tr("Subtitle 2"), tr("Underneath, for a second person"), second ?: tr("Off"), { page = SubPage.Two }) { if (going != null) Progressing(going) else if (wrong != null) Said(wrong, false) }
            } }
        }
    }
}

// The player's side: what can be Subtitle 2, as its own panel lists it.
private fun secondFiles(kept: List<Subtitle>, streams: Streams?, at: Int, on: Subtitle?) = (listOfNotNull(on) + secondChoices(kept, streams?.subtitles.orEmpty(), streams?.links?.getOrNull(at))).distinctBy { it.url }
private fun idOf(s: Subtitle) = "f" + md5(s.url).take(12)
internal fun remoteSeconds(p: Player, kept: List<Subtitle>, streams: Streams?, at: Int, on: Subtitle?, track: String?) =
    secondFiles(kept, streams, at, on).map { Triple(idOf(it), it.lang, it.url == on?.url) } + p.subtitleTracks.filter { p.canBeSecond(it) }.map { Triple("t" + it.id, it.label, it.id == track) }
internal fun secondNamed(kept: List<Subtitle>, streams: Streams?, at: Int, on: Subtitle?, id: String?) = id?.let { secondFiles(kept, streams, at, on).firstOrNull { s -> idOf(s) == it } }
/** Its language is kept for the next videos, as when it is picked in the player. */
internal fun keepSecond(store: Store, on: Boolean, name: String?) = store.setPrefs { it.copy(subtitleToo = if (on) name?.let(::spokenIn) ?: it.subtitleToo else null) }
