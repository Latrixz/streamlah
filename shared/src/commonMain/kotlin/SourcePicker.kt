package com.streamlah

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
fun kindsOf(s: Source) = kinds.filter { (_, t) -> s.types.any(t::contains) }.map { it.first }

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
    // On a phone it lies over the banner's picture: glass, so it reads on any art.
    Row(
        modifier.pressable(22.dp) { nav.push(Screen.PickSource) }.then(if (glass) Modifier.glassy(shape) else Modifier.background(Ink.raised, shape)).height(44.dp).padding(start = 8.dp, end = if (glass) 12.dp else 16.dp),
        Arrangement.spacedBy(if (glass) 8.dp else 10.dp), Alignment.CenterVertically,
    ) {
        Logo(s.iconUrl, s.name, 28.dp)
        Txt(s.name, type.label, Modifier.weight(1f, fill = false).widthIn(max = 220.dp))
        Icon(Icons.down, 16.dp, if (glass) Ink.ivory.copy(alpha = .7f) else Ink.mute)
    }
}

@Composable
fun SourcePicker(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val all = store.homeSources
    val typed = remember { androidx.compose.foundation.text.input.TextFieldState() }
    val query = typed.text.toString()
    var kind by remember { mutableStateOf<String?>(null) }
    var language by remember { mutableStateOf<String?>(null) }
    val codes = remember(all) { all.groupingBy(::languageOf).eachCount().entries.sortedByDescending { it.value }.map { it.key } }
    val present = remember(all) { kinds.map { it.first }.filter { k -> all.any { k in kindsOf(it) } } }
    val groups = remember(all, query, kind, language) { groupSources(all, query, kind, language) }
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
        Column(Modifier.fillMaxSize().padding(top = 28.dp)) {
            val search = @Composable { m: Modifier -> Field(typed, tr("Find a source"), m, ImeAction.Search) {} }
            if (wide) Row(Modifier.fillMaxWidth().padding(horizontal = edge), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                PageName(tr("Sources"), nav); search(Modifier.width(320.dp))
            } else Column(Modifier.padding(horizontal = edge)) { PageName(tr("Sources"), nav, Modifier.padding(bottom = 14.dp)); search(Modifier.fillMaxWidth()) }
            Margins(edge, edge) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).padding(top = 16.dp, bottom = 8.dp).focusGroup(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Chip(tr("All"), kind == null && language == null) { kind = null; language = null } }
                items(present) { k -> Chip(tr(k), kind == k) { kind = if (kind == k) null else k } }
                if (codes.size > 1) {
                    item { Box(Modifier.padding(horizontal = 4.dp, vertical = 6.dp).size(1.dp, 24.dp).background(Ink.line)) }
                    items(codes) { c -> Chip(languageName(c), language == c) { language = if (language == c) null else c } }
                }
            } }
            if (groups.isEmpty()) Txt(tr("No source matches."), type.body, Modifier.padding(horizontal = edge, vertical = 20.dp))
            Margins(24.dp, 64.dp) { LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, PaddingValues(edge, 10.dp, edge, 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (g in groups) {
                    if (g.language != null) item(key = "lang:${g.language}", contentType = 0) {
                        Row(Modifier.padding(top = 12.dp, bottom = 2.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Txt(languageName(g.language), type.row); Txt("${g.sources.size}", type.small) }
                    }
                    items(g.sources.chunked(columns), key = { it[0].id }, contentType = { 1 }) { line ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            for (s in line) SourceCard(s, s.id == store.current?.id, Modifier.weight(1f).then(if (s.id == store.current?.id) Modifier.focusRequester(on) else Modifier), onLong = { offerRemoval(s, store, nav) }) {
                                nav.pop(); if (s.id != store.current?.id) { nav.banner = 0; nav.opened = null; nav.lead = null; nav.stage = true; nav.homeTop++; store.choose(s) }
                            }
                            repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            } }
        }
    }
}

/** Held: it can be removed here, as in Settings. What goes is its extension (or add-on), so the other sources in it go too. */
private fun offerRemoval(s: Source, store: Store, nav: Nav) {
    val ext = store.saved.installed.firstOrNull { i -> i.sources.any { it.id == s.id } }
    val addon = if (ext == null) s.addon?.let { a -> store.saved.addons.firstOrNull { it.base == a } } else null
    if (ext == null && addon == null) return
    val others = ext?.sources.orEmpty().map { it.name }.distinct().filter { it != s.name }
    val note = if (ext != null && others.isNotEmpty()) tr("It comes in {1}, which is removed with {2}", ext.info.name, others.joinToString(", ")) else null
    nav.sheet = Sheet(tr("Remove {1}?", s.name), note, listOf(tr("Keep it") to {}, tr("Remove it") to {
        val wasOn = store.current?.id == s.id || ext?.sources?.any { it.id == store.current?.id } == true
        if (ext != null) store.forgetExtension(ext) else if (addon != null) store.removeAddon(addon)
        // Home starts again on whichever source is now first.
        if (wasOn) { nav.banner = 0; nav.opened = null; nav.lead = null; nav.stage = true; nav.homeTop++ }
    }))
}

@Composable
private fun SourceCard(s: Source, on: Boolean, modifier: Modifier, onLong: () -> Unit, onClick: () -> Unit) {
    val type = LocalType.current
    Row(
        modifier.pressable(14.dp, onLong = onLong, onClick = onClick).background(if (on) Ink.line else Ink.raised, RoundedCornerShape(14.dp)).height(64.dp).padding(horizontal = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Logo(s.iconUrl, s.name, 40.dp)
        Column(Modifier.weight(1f)) {
            Txt(s.name, type.label)
            kindsOf(s).takeIf { it.isNotEmpty() }?.let { Txt(it.joinToString(" · ") { k -> tr(k) }, type.small, Modifier.padding(top = 2.dp)) }
        }
        if (on) Icon(Icons.check, 18.dp, Ink.pandan)
    }
}
