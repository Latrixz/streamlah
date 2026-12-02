package com.streamlah

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch


enum class Kind(val label: String) { CloudStream("CloudStream"), Stremio("Stremio"), Nuvio("Nuvio") }

/** Lists as cards, each opening on a page of its own: with several, one long page would be no use. */
@Composable
fun ExtensionsScreen(s: Screen.Extensions, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 56.dp else 20.dp
    val first = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { if (s.opened == null || !back.take()) first.take() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { store.findTips() }
    if (store.platform.keys) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; if (s.opened != null) back.take() } } }
    // Adding and removing take away what was in focus: on to the new one, or the tab.
    val count = Triple(store.saved.repos.size, store.saved.addons.size, store.saved.nuvio.size)
    var was by remember { mutableStateOf(count) }
    if (store.platform.keys) LaunchedEffect(count) {
        if (count == was) return@LaunchedEffect
        val (repos, addons, lists) = was; was = count
        if (count.first > repos) s.opened = store.saved.repos.last().url else if (count.second > addons) s.opened = store.saved.addons.last().base else if (count.third > lists) s.opened = store.saved.nuvio.last().url
        if (count.first < repos || count.second < addons || count.third < lists || !back.take()) first.take()
    }
    LaunchedEffect(Unit) { if (store.saved.repos.isNotEmpty() && store.platform.now() - store.saved.checkedAt > 60_000) store.refreshRepos(quiet = true) }
    Margins(150.dp, 70.dp) { LazyColumn(Modifier.fillMaxSize().background(Ink.base), contentPadding = PaddingValues(edge, 28.dp + barHeight(), edge, 100.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { PageName(tr("Extensions"), nav) }
        item {
            Margins(24.dp, 24.dp) { LazyRow(Modifier.padding(top = 10.dp, bottom = 8.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(6.dp)) {
                items(Kind.entries) { k -> Chip(k.label, s.kind == k, if (s.kind == k) Modifier.focusRequester(first) else Modifier) { s.kind = k } }
            } }
        }
        when (s.kind) {
            Kind.CloudStream -> {
                item { AddField(tr("Address or short code, such as csasian"), "repo") { store.addRepo(it).await() } }
                val repos = store.saved.repos
                if (repos.isEmpty()) item { Txt(tr("Add a list, then choose the extensions you want from it."), type.body, Modifier.padding(top = 10.dp), 2) }
                else item {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Txt(tr("Lists"), type.row, Modifier.weight(1f))
                        if (store.busy["refresh"] == true) Busy() else Button(tr("Check for updates")) { store.refreshRepos() }
                        if (store.updates > 0) Button(tr("Update {1}", store.updates), null, Look.Primary) { store.updateAll() }
                    }
                }
                items(repos, key = { it.url }) { r ->
                    val mine = store.installedOf(r); val newer = mine.count { store.newer(it, r) != null }
                    val tip = store.tipOf(r)
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Wide(
                        r.iconUrl, r.name, listOfNotNull(counted(r.plugins.size, "extension"), tr("{1} added", mine.size), if (newer > 0) tr("{1} to update", newer) else null).joinToString("  ·  "),
                        Modifier.weight(1f).then(if (s.opened == r.url) Modifier.focusRequester(back) else Modifier),
                    ) { s.opened = r.url; nav.push(Screen.InList(r.url)) }
                    // One cup for who keeps the list, however many of its extensions are in.
                    if (tip != null) { val id = r.url + " tip"; TipButton(Modifier.then(if (s.opened == id) Modifier.focusRequester(back) else Modifier), 74.dp) { s.opened = id; scope.launch { if (!store.showSupport(r)) nav.tip = tr("Buy the creator of {1} a coffee", r.name) to tip } } } }
                }
                if (repos.isNotEmpty()) item { val on = store.prefs.autoUpdate; Pick(tr("Update extensions by themselves"), on, value = if (on) tr("On") else tr("Off"), note = tr("Each time the app starts, and when a list is opened")) { store.setPrefs { it.copy(autoUpdate = !it.autoUpdate) } } }
                // Their list went; they still work.
                val lone = store.saved.installed.filter { i -> repos.none { r -> store.installedOf(r).any { it.key == i.key } } }
                if (lone.isNotEmpty()) item { Txt(tr("Without a list"), type.row, Modifier.padding(top = 14.dp)) }
                items(lone, key = { "lone" + it.key }) { i -> Wide(i.info.iconUrl?.replace("%size%", "128"), i.info.name, tr("Its list was removed, so it isn't updated"), Modifier) {
                    nav.sheet = Sheet(i.info.name, null, listOf(tr("Keep it") to {}, tr("Remove it") to { store.forgetExtension(i) }))
                } }
            }
            Kind.Nuvio -> {
                item { AddField(tr("List address, or a nuvio:// link"), "nuvio") { store.addNuvio(it).await() } }
                if (store.saved.addons.none { "cinemeta" in it.base }) item { Wide(null, "Cinemeta", tr("Films and series by name. Scrapers find streams for its titles"), Modifier) { store.addAddon("https://v3-cinemeta.strem.io") } }
                if (store.saved.nuvio.isNotEmpty()) item { Txt(tr("Lists"), type.row, Modifier.padding(top = 10.dp)) }
                items(store.saved.nuvio, key = { it.url }) { l ->
                    Wide(null, l.name, listOfNotNull(counted(l.scrapers.size, "scraper"), tr("{1} on", l.scrapers.count { l.on(it) }), l.version.ifEmpty { null }).joinToString("  ·  "), if (s.opened == l.url) Modifier.focusRequester(back) else Modifier) { s.opened = l.url; nav.push(Screen.InNuvio(l.url)) }
                }
                item { Txt(tr("Scrapers find streams for Cinemeta's titles. Every one that is on is asked at each Play, so the fewer, the sooner. Some need a TMDB key of your own."), type.small, Modifier.padding(top = 12.dp), 3) }
                item { Wide(null, tr("TMDB key"), tr("In Services and keys"), Modifier) { nav.push(Screen.Setting(Part.Services)) } }
            }
            Kind.Stremio -> {
                item { AddField(tr("Add-on address, or a stremio:// link"), "addon") { store.addAddon(it).await() } }
                if (store.saved.addons.none { "cinemeta" in it.base }) item { Wide(null, "Cinemeta", tr("Films and series by name. Add-ons with streams need it or one like it"), Modifier) { store.addAddon("https://v3-cinemeta.strem.io") } }
                if (store.saved.addons.isNotEmpty()) item { Txt(tr("Added"), type.row, Modifier.padding(top = 10.dp)) }
                items(store.saved.addons, key = { it.base }) { a ->
                    val gives = listOfNotNull(if (a.catalogs.isNotEmpty()) counted(a.catalogs.size, "catalog") else null, if (a.resources.any { it.name == "stream" }) "streams" else null, if (a.resources.any { it.name == "subtitles" }) "subtitles" else null)
                    Wide(a.logo, a.name, (gives + listOfNotNull(a.version.ifEmpty { null })).joinToString("  ·  "), if (s.opened == a.base) Modifier.focusRequester(back) else Modifier) {
                        nav.sheet = Sheet(a.name, a.about, listOf(tr("Keep it") to {}, tr("Look for changes") to { store.addAddon(a.base) }, tr("Remove it") to { store.removeAddon(a) }))
                    }
                }
                item { Txt(tr("Torrents can't be played yet, so add-ons that only give torrents show nothing to play."), type.small, Modifier.padding(top = 12.dp), 2) }
            }
        }
    } }
}

@Composable
private fun AddField(hint: String, busy: String, onAdd: suspend (String) -> Boolean) {
    val store = LocalStore.current
    val text = remember { TextFieldState() }
    val scope = rememberCoroutineScope()
    // What was typed stays until it has been taken.
    fun add() { val t = text.text.toString(); if (t.isNotBlank() && store.busy[busy] != true) scope.launch { if (onAdd(t) && text.text.toString() == t) text.clearText() } }
    Row(Modifier.widthIn(max = 760.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Field(text, hint, Modifier.weight(1f), ImeAction.Done) { add() }
        if (store.busy[busy] == true) Busy() else Button(tr("Add"), Icons.plus, Look.Primary) { add() }
    }
}

@Composable
private fun Wide(icon: String?, name: String, note: String, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current
    Row(modifier.fillMaxWidth().pressable(14.dp, onClick = onClick).background(Ink.raised, RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Logo(icon, name, 46.dp)
        Column(Modifier.weight(1f)) { Txt(name, type.label); Txt(note, type.small, Modifier.padding(top = 2.dp)) }
        Icon(Icons.forward, 18.dp, Ink.mute)
    }
}

@Composable
private fun TipButton(modifier: Modifier, height: androidx.compose.ui.unit.Dp, onClick: () -> Unit) =
    Box(modifier.pressable(14.dp, onClick = onClick).size(64.dp, height).background(Ink.raised, RoundedCornerShape(14.dp)), Alignment.Center) { Icon(Icons.coffee, 24.dp, if (Ink.light) Color(0xFFA86A00) else Color(0xFFFFDD00)) }

/** One list: find in it, by name, language and whether it is added. */
@Composable
fun ListScreen(s: Screen.InList, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val repo = store.saved.repos.firstOrNull { it.url == s.url } ?: return LaunchedEffect(Unit) { nav.pop() }
    val edge = if (wide) 56.dp else 20.dp
    val typed = remember { TextFieldState() }
    var language by remember { mutableStateOf<String?>(null) }
    var mine by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val have = store.installedOf(repo).associateBy { it.info.internalName }
    fun code(p: PluginInfo) = p.language?.split('-', '_')?.firstOrNull()?.lowercase()?.ifEmpty { null } ?: "other"
    val codes = remember(repo) { repo.plugins.groupingBy(::code).eachCount().entries.sortedByDescending { it.value }.map { it.key } }
    val q = typed.text.toString().trim().lowercase()
    val shown = repo.plugins.filter { p -> (language == null || code(p) == language) && (!mine || p.internalName in have) && (q.isEmpty() || q in p.name.lowercase() || q in p.internalName.lowercase()) }
    val columns = if (wide) 2 else 1
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { store.findTips() }
    LaunchedEffect(Unit) { store.scope.launch { store.look(repo) } }
    // Closing what one of them opened comes back to it.
    var pressed by remember { mutableStateOf<String?>(null) }
    val back = remember { FocusRequester() }
    if (store.platform.keys) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; back.take() } } }
    Column(Modifier.fillMaxSize().background(Ink.base).clearOfTop()) {
        // Stays put: only what is below it scrolls.
            val buttons = @Composable {
                val newer = have.values.count { store.newer(it, repo) != null }
                if (newer > 0) Button(tr("Update {1}", newer), null, Look.Primary) { store.updateAll(repo) }
                val tip = store.tipOf(repo)
                if (tip != null) Button(tr("Tip the creator"), Icons.coffee) { scope.launch { if (!store.showSupport(repo)) nav.tip = tr("Buy the creator of {1} a coffee", repo.name) to tip } }
                Button(tr("Remove list"), look = Look.Quiet) {
                    nav.sheet = Sheet(tr("Remove {1}?", repo.name), if (have.isEmpty()) null else tr("{1} of its extensions are added.", have.size), listOfNotNull(
                        tr("Keep it") to {},
                        if (have.isNotEmpty()) tr("Remove it and its extensions") to { nav.pop(); store.removeRepo(repo, true); Unit } else null,
                        (if (have.isEmpty()) tr("Remove it") else tr("Remove only the list")) to { nav.pop(); store.removeRepo(repo, false); Unit },
                    ))
                }
            }
            val named = @Composable { m: Modifier -> Column(m) { Txt(repo.name, type.title); Txt(counted(repo.plugins.size, "extension") + tr("  ·  {1} added", have.size), type.small, Modifier.padding(top = 3.dp)) } }
            Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 24.dp, bottom = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                BackKey(nav)
                Logo(repo.iconUrl, repo.name, 56.dp)
                named(Modifier.weight(1f))
                if (wide) buttons()
            }
            if (!wide) Row(Modifier.padding(start = edge, end = edge, bottom = 6.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) { buttons() }
        Margins(70.dp, 70.dp) { LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(edge, 8.dp, edge, 100.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Field(typed, tr("Find an extension"), Modifier.widthIn(max = 620.dp).fillMaxWidth().focusRequester(first)) {} }
        item {
            Margins(24.dp, 24.dp) { LazyRow(Modifier.padding(vertical = 6.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(6.dp)) {
                item { Chip(tr("All"), language == null && !mine) { language = null; mine = false } }
                item { Chip(tr("Added"), mine) { mine = !mine } }
                if (codes.size > 1) items(codes) { c -> Chip(languageName(c), language == c) { language = if (language == c) null else c } }
            } }
        }
        if (shown.isEmpty()) item { Txt(tr("Nothing matches."), type.body) }
        items(shown.chunked(columns), key = { it[0].internalName }, contentType = { 1 }) { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (p in line) Extension(p, repo, have[p.internalName], nav, Modifier.weight(1f), { id -> if (pressed == id) Modifier.focusRequester(back) else Modifier }) { pressed = it }
                if (line.size < columns) Spacer(Modifier.weight(1f))
            }
        }
        } }
    }
}

@Composable
private fun Extension(p: PluginInfo, repo: Repo, have: Installed?, nav: Nav, modifier: Modifier, mark: (String) -> Modifier, onPress: (String) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    val newer = have?.let { store.newer(it, repo) }
    Row(
        modifier.then(mark(p.internalName)).pressable(14.dp) {
            onPress(p.internalName)
            if (have == null && p.status == 0) store.notice = tr("Its makers marked {1} as down", p.name)
            else if (have != null) nav.sheet = Sheet(p.name, p.description, listOfNotNull(tr("Keep it") to {}, if (have.hasSettings) tr("Its settings") to { store.openSettings(have); Unit } else null, if (have.path in store.platform.notes) tr("Support") to { store.platform.showNotes(have.path) } else null, if (newer != null) tr("Update it") to { store.updateAll(repo); Unit } else null, tr("Remove it") to { store.toggleInstall(p, repo); Unit }))
            else store.toggleInstall(p, repo)
        }.background(Ink.raised, RoundedCornerShape(14.dp)).height(70.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Logo(p.iconUrl?.replace("%size%", "128"), p.name, 42.dp)
        Column(Modifier.weight(1f)) {
            Txt(p.name, if (p.status == 0) type.label.copy(color = Ink.mute) else type.label)
            Txt(listOfNotNull(if (p.status == 0) tr("Down") else if (newer != null) tr("Update") else null, p.language?.uppercase(), p.tvTypes?.take(3)?.joinToString(", ") { typeName(it) }?.ifEmpty { null }).joinToString("  ·  "), type.small, Modifier.padding(top = 2.dp))
        }
        if (store.busy[repo.url + p.internalName] == true) Busy()
        else Icon(if (have != null) Icons.check else Icons.plus, 20.dp, if (newer != null) Ink.chili else if (have != null) Ink.pandan else Ink.mute)
    }
}

/** A Nuvio list's scrapers, each on or off. */
@Composable
fun NuvioScreen(s: Screen.InNuvio, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val l = store.saved.nuvio.firstOrNull { it.url == s.url } ?: return LaunchedEffect(Unit) { nav.pop() }
    val edge = if (wide) 56.dp else 20.dp
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    Column(Modifier.fillMaxSize().background(Ink.base).clearOfTop()) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 24.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            BackKey(nav)
            Column(Modifier.weight(1f)) { Txt(l.name, type.title); Txt(tr("{1}  ·  {2} on", counted(l.scrapers.size, "scraper"), l.scrapers.count { l.on(it) }), type.small, Modifier.padding(top = 3.dp)) }
            if (wide) {
                Button(tr("All on"), modifier = Modifier.focusRequester(first)) { store.turnAll(l, true) }
                Button(tr("All off")) { store.turnAll(l, false) }
                if (store.busy["nuvio"] == true) Busy() else Button(tr("Refresh")) { store.addNuvio(l.url) }
                Button(tr("Remove list"), look = Look.Quiet) { nav.sheet = Sheet(tr("Remove {1}?", l.name), null, listOf(tr("Keep it") to {}, tr("Remove it") to { nav.pop(); store.removeNuvio(l); Unit })) }
            }
        }
        if (!wide) Row(Modifier.padding(start = edge, end = edge, bottom = 6.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
            Button(tr("All on"), modifier = Modifier.focusRequester(first)) { store.turnAll(l, true) }
            Button(tr("All off")) { store.turnAll(l, false) }
            if (store.busy["nuvio"] == true) Busy() else Button(tr("Refresh")) { store.addNuvio(l.url) }
            Button(tr("Remove list"), look = Look.Quiet) { nav.sheet = Sheet(tr("Remove {1}?", l.name), null, listOf(tr("Keep it") to {}, tr("Remove it") to { nav.pop(); store.removeNuvio(l); Unit })) }
        }
        val columns = if (wide) 2 else 1
        Margins(70.dp, 70.dp) { LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(edge, 8.dp, edge, 100.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(l.scrapers.chunked(columns), key = { it[0].id }, contentType = { 1 }) { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (x in line) Row(Modifier.weight(1f).pressable(14.dp) { store.turn(l, x) }.background(Ink.raised, RoundedCornerShape(14.dp)).height(70.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        Logo(x.logo, x.name, 42.dp)
                        Column(Modifier.weight(1f)) {
                            Txt(x.name, type.label)
                            Txt(listOfNotNull(x.types.joinToString(", ") { if (it == "movie") tr("Films") else if (it == "tv") tr("Series") else it }, x.languages.take(3).joinToString(", ").ifEmpty { null }).joinToString("  ·  "), type.small, Modifier.padding(top = 2.dp))
                        }
                        val on = l.on(x); Txt(if (on) tr("On") else tr("Off"), type.small.copy(color = if (on) Ink.pandan else Ink.mute))
                    }
                    if (line.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        } }
    }
}
