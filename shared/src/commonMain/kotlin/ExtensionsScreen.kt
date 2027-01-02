package com.streamlah

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*


enum class Kind(private val name_: String) {
    CloudStream("CloudStream"), Stremio("Stremio"), Nuvio("Nuvio"), SkyStream("SkyStream"), Manga("Manga"), Aniyomi("Aniyomi"), Novels("Novels"), Mangayomi("Mangayomi"), Vega("Vega"), Yorin("Yorin"), Sora("Sora"), Aidoku("Aidoku"), Kotatsu("Kotatsu"), Music("Music"), Websites("Websites");
    /** The others are names; Manga, Novels, Music and Websites are words. */
    val label get() = if (this == Manga) tr("Manga") else if (this == Novels) tr("Novels") else if (this == Music) tr("Music") else if (this == Websites) tr("Websites") else name_
}

/** Lists as cards, each opening on a page of its own: with several, one long page would be no use. */
@Composable
fun ExtensionsScreen(s: Screen.Extensions, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 56.dp else 20.dp
    val first = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    // Beside the list of Settings, only once it is gone into (right or OK), as Settings' own pages.
    val go = LocalPaneGo.current?.value
    if (store.platform.keys) LaunchedEffect(go) { if (go == 0) return@LaunchedEffect; if (s.opened == null || !back.take()) first.take() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { store.findTips() }
    if (store.platform.keys) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; if (s.opened != null) back.take() } } }
    // Adding and removing take away what was in focus: on to the new one, or the tab.
    val count = Triple(store.saved.repos.size, store.saved.addons.size, store.saved.nuvio.size)
    var was by remember { mutableStateOf(count) }
    if (store.platform.keys) LaunchedEffect(count) {
        if (count == was) return@LaunchedEffect
        val (repos, addons, lists) = was; was = count
        // Install all brings lists of its own accord: the remote stays on its card.
        if (store.discovery.many.run != null) return@LaunchedEffect
        if (count.first > repos) s.opened = store.saved.repos.last().url else if (count.second > addons) s.opened = store.saved.addons.last().base else if (count.third > lists) s.opened = store.saved.nuvio.last().url
        if (count.first < repos || count.second < addons || count.third < lists || !back.take()) first.take()
    }
    LaunchedEffect(Unit) { if (store.saved.repos.isNotEmpty() && store.platform.now() - store.saved.checkedAt > 60_000) store.refreshRepos(quiet = true) }
    if (s.tab == Pane.Discover) LaunchedEffect(store.prefs.directory) { store.discovery.open() }
    // Taken to another tab by a button (Add by address): Back, or Esc, goes back to where it was.
    store.platform.BackHandler(s.came != null) { s.came?.let { s.tab = it }; s.came = null }
    // Choosing several installed ones to turn off or on (Select): Back, or Esc, stops choosing.
    val pick = remember(s.kind, s.tab) { Picking() }
    store.platform.BackHandler(pick.keys != null) { pick.keys = null }
    val shown = if (s.tab == Pane.Discover) discoverShown(s.find) else emptyList()
    val rows = if (s.tab == Pane.Discover) discoverRows(s.find, shown) else emptyList()
    val gathered = if (s.tab == Pane.Discover) gathered(s.find, shown) else null
    val columns = if (wide) 2 else 1
    // Sources of this kind added from more than one list; and whether to say so to who hasn't turned on looking for them.
    val twice by remember(s.kind, s.tab) { derivedStateOf { if (s.tab == Pane.Installed && (s.kind == Kind.CloudStream || s.kind == Kind.Vega)) store.sameSources(s.kind == Kind.Vega).sumOf { it.names.size } else 0 } }
    val twiceNews by remember(s.kind, s.tab) { derivedStateOf { twice > 0 && store.twiceNews() } }
    // Beside the list of Settings: as its pages are, in the middle with their edges, its name and what it is for at the top. Its lines
    // there (Discover, Installed) are its tabs; Updates, a sign by Installed's name. Gone into, the first thing in it takes the focus.
    val paned = LocalPaned.current
    val middle = centred(780.dp, 28.dp)
    val side = if (paned) middle.side else edge
    Box(Modifier.fillMaxSize()) {
    Margins(150.dp, 70.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().ground().then(if (paned) middle.modifier.focusRequester(first).focusGroup() else Modifier).scrollBar(barred), barred, contentPadding = PaddingValues(side, 28.dp + barHeight(), side, 100.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (paned) Box(Modifier.weight(1f)) {
                    when (s.tab) {
                        Pane.Discover -> PageHead(tr("Discover"), nav, tr("Extensions from a directory, to install with one press"))
                        Pane.Installed -> PageHead(tr("Installed"), nav, tr("CloudStream, Stremio, Aniyomi, SkyStream, Nuvio, manga and novels"))
                        Pane.Updates -> PageHead(Pane.Updates.label, nav)
                    }
                }
                else Box(Modifier.weight(1f)) { PageName(tr("Extensions"), nav, onBack = { val c = s.came; if (c != null) { s.tab = c; s.came = null } else nav.pop() }) }
                // Beside the list: what is to update, a press away, by Installed's name.
                if (paned && s.tab == Pane.Installed && store.updates > 0) Box(Modifier.padding(end = 10.dp)) {
                    Box(Modifier.pressable(22.dp) { s.came = Pane.Installed; s.tab = Pane.Updates }.size(44.dp).background(Ink.raised, RoundedCornerShape(22.dp)).semantics { contentDescription = tr("{1} to update", store.updates) }, Alignment.Center) { Icon(Icons.refresh, 20.dp, Ink.pandan) }
                    Box(Modifier.align(Alignment.TopEnd).size(18.dp).background(Ink.pandan, RoundedCornerShape(9.dp)), Alignment.Center) { Txt(if (store.updates > 9) "9+" else store.updates.toString(), type.small.copy(color = Ink.on, fontSize = 10.sp)) }
                }
                // All of them to another device or a friend, as one link (Settings, Share extensions).
                if (s.tab == Pane.Installed && (store.saved.repos.isNotEmpty() || store.saved.addons.isNotEmpty() || store.saved.nuvio.isNotEmpty())) Box(Modifier.padding(end = 10.dp)) {
                    Box(Modifier.pressable(22.dp) { nav.sharing = ShareFrom.Extensions; nav.push(Screen.Setting(Part.Share)) }.size(44.dp).background(Ink.raised, RoundedCornerShape(22.dp)).semantics { contentDescription = tr("Share extensions") }, Alignment.Center) { Icon(Icons.link, 20.dp, Ink.ivory) }
                }
                // A phone's Discover: its directory changed from here, a button as the others by the name (on its own line under the
                // filters it was words floating over a gap, not seen as a button). Pressed again, its box closes.
                if (!wide && !paned && s.tab == Pane.Discover && store.prefs.directory.isNotBlank()) Box(Modifier.padding(end = 10.dp)) {
                    val on = s.find.changing
                    Box(Modifier.pressable(22.dp) { s.find.changing = !on }.size(44.dp).background(if (on) Ink.ivory else Ink.raised, RoundedCornerShape(22.dp)).semantics { contentDescription = tr("Change directory") }, Alignment.Center) { Icon(Icons.compass, 20.dp, if (on) Ink.base else Ink.ivory) }
                }
                // The one Add box: a link of any kind, a code, or a search, from any tab (the tabs have no fields of their own).
                // Named, not a sign alone: it is the only way to add here. Opened on a kind's tab, what is typed is read as that kind's.
                // A phone's has no room for it beside the name (it went onto two lines): its sign alone, by the tabs.
                if (wide || paned) Box(Modifier.padding(end = 10.dp)) { Button(tr("Add"), Icons.plus, Look.Primary) { nav.adding = Adding(kind = if (s.tab == Pane.Installed) s.kind else null) } }
                // However many there are, it is at hand: at the top.
                // A phone has room for its sign alone: the words pushed the page's name onto two lines.
                // Those found not working, as they were used or checked, are counted on it: there they can be removed.
                // CloudStream's sources and Vega's providers, each on its own tab.
                val checked = if (s.tab != Pane.Installed || (s.kind != Kind.CloudStream && s.kind != Kind.Vega)) emptyList() else store.checkable.filter { it.vega == (s.kind == Kind.Vega) }
                if (checked.isNotEmpty()) {
                    LaunchedEffect(Unit) { store.readChecks() }
                    val broken = checked.count { store.checks[it.id]?.let { c -> c.health == Store.Health.Broken && !c.running } == true }
                    if (LocalWide.current) Button(if (broken > 0) tr("{1} not working", counted(broken, "source")) else tr("Check sources"), if (broken > 0) Icons.pulse else Icons.forward) { nav.push(Screen.CheckSources(s.kind == Kind.Vega)) }
                    else Box { Box(Modifier.pressable(22.dp) { nav.push(Screen.CheckSources(s.kind == Kind.Vega)) }.size(44.dp).background(Ink.raised, RoundedCornerShape(22.dp)), Alignment.Center) { Icon(Icons.pulse, 22.dp, if (broken > 0) Ink.chili else Ink.pandan) }
                        if (broken > 0) Box(Modifier.align(Alignment.TopEnd).size(18.dp).background(Ink.chili, RoundedCornerShape(9.dp)), Alignment.Center) { Txt(if (broken > 9) "9+" else broken.toString(), type.small.copy(color = Color.White, fontSize = 10.sp)) }
                    }
                }
            }
        }
        if (!paned) item { Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { PaneTabs(s, first) }
            if (!wide) {
                Box(Modifier.pressable(24.dp) { nav.adding = Adding(kind = if (s.tab == Pane.Installed) s.kind else null) }.size(48.dp).background(Ink.pandan, RoundedCornerShape(24.dp)).semantics { contentDescription = tr("Add") }, Alignment.Center) { Icon(Icons.plus, 22.dp, Ink.on) }
            }
        } }
        if (s.tab == Pane.Discover) discover(s, nav, shown, rows, columns, store.prefs.directory.isBlank() && store.discovery.offers.isEmpty(), directoryHere = wide || paned || store.prefs.directory.isBlank(), gathered = gathered, installing = store.discovery.many.run != null)
        if (s.tab == Pane.Updates) updates(nav)
        if (s.tab == Pane.Installed) item {
            Margins(24.dp, 24.dp) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).padding(top = 4.dp, bottom = 8.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(6.dp)) {
                items(Kind.entries.filter { (it != Kind.Manga && it != Kind.Aniyomi || store.platform.reads) && (it != Kind.Aidoku || store.platform.reads && store.platform.runsAidoku) && (it != Kind.Kotatsu || store.platform.reads) && (it != Kind.Websites || store.websites.can) }) { k -> KindChip(k, store.countOf(k), s.kind == k) { s.kind = k } }
            } }
        }
        if (s.tab == Pane.Installed) when (s.kind) {
            Kind.CloudStream, Kind.Manga, Kind.Aniyomi, Kind.SkyStream, Kind.Novels, Kind.Mangayomi, Kind.Vega, Kind.Yorin, Kind.Sora, Kind.Aidoku, Kind.Kotatsu -> {
                val manga = s.kind == Kind.Manga; val anime = s.kind == Kind.Aniyomi; val sky = s.kind == Kind.SkyStream; val novel = s.kind == Kind.Novels; val myo = s.kind == Kind.Mangayomi; val vega = s.kind == Kind.Vega; val yorin = s.kind == Kind.Yorin; val sora = s.kind == Kind.Sora; val aidoku = s.kind == Kind.Aidoku; val kotatsu = s.kind == Kind.Kotatsu
                // Choosing: all of this kind, from every list, each ticked or not; turned off or on at once.
                val picked = pick.keys
                if (picked != null) {
                    val all = store.installedOf(s.kind)
                    item(key = " turn bar") { TurnBar(false, all.map { it.key to it.off }, picked, { pick.keys = it }) { k, off -> store.turnExtensions(k, off) } }
                    joined(all, " picking") { i -> PickLine(i.info.iconUrl?.replace("%size%", "128"), i.info.name, store.extensionIndex().listName(i) ?: tr("Without a list"), i.off, i.key in picked) {
                        pick.keys = if (i.key in picked) picked - i.key else picked + i.key
                    } }
                } else {
                // More than a device short of memory holds: said, with those nothing here comes from to take out (Store.crowded, unusedHere).
                if (s.kind == Kind.CloudStream && store.crowded) {
                    item { LaunchedEffect(Unit) { store.readUsed(); runCatching { store.readKeptSources() } }; StatusCard(tr("{1} extensions is more than this device can hold", store.cloudStreamCount), tr("Each extension takes some of this device's memory once it is used, and with this many Streamlah can stand still or close. Keep the ones you use: open a list below to remove the others."), Health.Wrong, Modifier.padding(top = 10.dp), aboutLines = 10, titleLines = 3) }
                    val unused = store.unusedHere()
                    if (!unused.isNullOrEmpty()) {
                        item {
                            Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                                Txt(tr("Not watched, saved or on Home"), type.row, Modifier.weight(1f), 2)
                                Button(tr("Remove all {1}", unused.size)) { nav.sheet = Sheet(tr("Remove all {1}", unused.size), tr("Their lists stay, to add any of them again."), listOf(tr("Keep them") to {}, tr("Remove them") to { store.forgetExtensions(unused) })) }
                            }
                        }
                        item(key = " unused") { Joined(unused) { i -> Wide(i.info.iconUrl?.replace("%size%", "128"), i.info.name, i.sources.joinToString(", ") { it.name }, Modifier, dim = true) {
                            nav.sheet = Sheet(i.info.name, null, listOf(tr("Keep it") to {}, tr("Remove it") to { store.forgetExtension(i) }))
                        } } }
                    }
                }
                // Tsundoku's lists (Mihon's kind, of novels) with the novels' ones.
                val repos = store.saved.repos.filter { (if (it.hostNovel) novel else if (it.kotatsu) kotatsu else !kotatsu && it.manga == (manga || anime) && it.novel == novel) && it.anime == anime && it.sky == sky && it.myo == myo && it.vega == vega && it.yorin == yorin && it.sora == sora && it.aidoku == aidoku }
                if (repos.isEmpty()) item { Txt(if (kotatsu) tr("Add a Kotatsu plugin by its .jar address or its GitHub repository (UMA's, or another fork's), then choose the manga sources you want from it.") else if (aidoku) tr("Add an Aidoku list by its index.min.json, then choose the manga sources you want from it.") else if (sora) tr("Add Sora's modules by a library's modules.json, a module's own .json or a sora:// link, then choose the ones you want: anime, films and shows to play, manga and novels to read.") else if (yorin) tr("Add a Yorin list by its index.json or media.json (the other beside it comes too), then choose the sources you want: manga, and anime to play.") else if (vega) tr("Add a list of Vega's providers by its manifest.json, its GitHub repository or its maker's name, then choose the providers you want.") else if (myo) tr("Add a Mangayomi list by its index.json (those beside it come too), then choose the sources you want. Those in Dart can't run here.") else if (manga) tr("Add a list of manga extensions made for Mihon or Tachiyomi, then choose the sources you want from it.") else if (anime) tr("Add a list of anime extensions made for Aniyomi, then choose the sources you want from it.") else if (novel) tr("Add a list of LNReader's plugins, or of Tsundoku's or IReader's extensions, then choose the sites you want to read from.") else if (sky) tr("Add a list of SkyStream plugins, then choose the ones you want from it.") else tr("Add a list, then choose the extensions you want from it."), type.body, Modifier.padding(top = 10.dp), 5) }
                // The same source from more than one list, where asked to look for them: compared on a page of their own.
                if (twiceNews) item(key = " twice news") { TwiceNotice(twice, { nav.push(Screen.SameSources(vega)) }) {
                    store.hideTwice(); store.notice = tr("Hidden. Find sources added twice, under the lists, shows them again")
                    // What was in focus goes with the notice.
                    if (store.platform.keys) scope.launch { first.take() }
                } }
                if (twice > 0 && store.prefs.app.twins) item(key = " twice") {
                    Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Txt(tr("{1} added twice", counted(twice, "source")), type.row, Modifier.weight(1f), 2)
                        Button(tr("Compare them"), Icons.forward) { nav.push(Screen.SameSources(vega)) }
                    }
                }
                if (repos.isEmpty()) item { AddHere(s.kind, nav) }
                else item {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Txt(tr("Lists"), type.row, Modifier.weight(1f))
                        // Several turned off or on at once, kept installed.
                        if (store.installedOf(s.kind).isNotEmpty()) Button(tr("Select"), Icons.check) { pick.keys = emptySet() }
                        if (store.busy["refresh"] == true) Busy() else Button(tr("Check for updates")) { store.refreshRepos() }
                        if (store.updates > 0) Button(tr("Update {1}", store.updates), null, Look.Primary) { store.updateAll() }
                    }
                }
                // The lists as one card: what each has, what of it is added and to update, and the marks of those added.
                if (repos.isNotEmpty()) item(key = " lists") { Joined(repos) { r ->
                    val mine = store.installedOf(r); val newer = mine.count { store.newer(it, r) != null }; val offs = mine.count { it.off }
                    val tip = store.tipOf(r)
                    Wide(
                        r.iconUrl, r.name, "", if (s.opened == r.url) Modifier.focusRequester(back) else Modifier, r.description,
                        pills = listOfNotNull(Pill(if (r.kotatsu) counted(r.plugins.size, "source") else counted(r.plugins.size, "extension")), if (mine.isNotEmpty()) Pill(tr("{1} added", mine.size), good) else null, if (offs > 0) Pill(tr("{1} off", offs)) else null, if (newer > 0) Pill(tr("{1} to update", newer), Ink.pandan) else null),
                        end = {
                            if (wide && mine.isNotEmpty()) Faces(mine.take(3).map { it.info.iconUrl?.replace("%size%", "128") to it.info.name })
                            // One cup for who keeps the list, however many of its extensions are in.
                            if (tip != null) { val id = r.url + " tip"; TipButton(if (s.opened == id) Modifier.focusRequester(back) else Modifier) { s.opened = id; scope.launch { if (!store.showSupport(r)) nav.tip = tr("Buy the creator of {1} a coffee", r.name) to tip } } }
                            Icon(Icons.forward, 18.dp, Ink.mute)
                        },
                    ) { s.opened = r.url; nav.push(Screen.InList(r.url)) }
                } }
                if (repos.isNotEmpty()) item { Joined(if (s.kind == Kind.CloudStream || vega) listOf(true, false) else listOf(true)) { updates -> if (updates) { val on = store.prefs.autoUpdate; Pick(tr("Update extensions by themselves"), on, value = if (on) tr("On") else tr("Off"), note = tr("Each time the app starts, and when a list is opened"), lead = { SettingIcon(Icons.refresh, Hue.blue) }) { store.setPrefs { it.copy(autoUpdate = !it.autoUpdate) } } }
                    else { val on = store.prefs.app.twins; Pick(tr("Find sources added twice"), on, value = if (on) tr("On") else tr("Off"), note = if (on && twice == 0) tr("No source is added twice") else tr("Says which came from more than one list and how old each copy is. You choose what to remove"), noteLines = 4, lead = { SettingIcon(Icons.copy, Hue.violet) }) { store.findTwice(!on) } } } }
                // Their list went; they still work.
                val lone = store.saved.installed.filter { i -> (if (i.info.hostNovel) novel else if (i.info.kotatsu) kotatsu else !kotatsu && ((i.info.tvTypes == listOf(MangaParts.KIND)) == manga || myo || yorin || sora || aidoku) && i.sources.any { it.novel } == novel) && i.info.aidoku == aidoku && i.info.anime == anime && i.sources.any { it.sky } == sky && (i.info.myo != null && !i.info.yorin && !i.info.sora) == myo && i.info.yorin == yorin && i.info.sora == sora && i.sources.any { it.vega } == vega && store.saved.repos.none { r -> store.installedOf(r).any { it.key == i.key } } }
                if (lone.isNotEmpty()) item { Txt(tr("Without a list"), type.row, Modifier.padding(top = 14.dp)) }
                if (lone.isNotEmpty()) item(key = " lone") { Joined(lone) { i -> Wide(i.info.iconUrl?.replace("%size%", "128"), i.info.name, tr("Its list was removed, so it isn't updated"), Modifier, dim = true, pills = listOfNotNull(if (i.off) Pill(tr("Off")) else null)) {
                    nav.sheet = menuOf(i.info.name, null, listOf(turnDoing(i.off) { store.turnExtensions(listOf(i.key), !i.off) }, moveDoing(store, nav, i.info.name, i.sources.mapTo(HashSet()) { it.id }), Doing(tr("Remove it"), Icons.bin, danger = true) { store.forgetExtension(i) }), note = tr("Its list was removed, so it isn't updated")) { Logo(i.info.iconUrl?.replace("%size%", "128"), i.info.name, 56.dp) }
                } } }
                }
            }
            Kind.Music -> {
                val m = store.music
                if (store.saved.musicLists.isEmpty()) item { Txt(tr("Add a list of music sources by its address, then turn on the ones you want: they show beside Audius and radio in Music. Streamlah doesn't make or check these sources: what they play is their makers' to answer for."), type.body, Modifier.padding(top = 10.dp), 4) }
                if (store.saved.musicLists.isEmpty()) item { AddHere(s.kind, nav) }
                else item {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Txt(tr("Lists"), type.row, Modifier.weight(1f))
                        if (store.busy["music lists"] == true) Busy() else Button(tr("Check for updates")) { scope.launch { store.busy["music lists"] = true; try { m.refreshLists() } finally { store.busy["music lists"] = false } } }
                    }
                }
                for (l in store.saved.musicLists) {
                    item(key = "ml" + l.url) {
                        Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Txt(l.name, type.row); Txt(l.url, type.small) }
                            Button(tr("Remove it")) { nav.sheet = Sheet(l.name, l.url, listOf(tr("Keep it") to {}, tr("Remove it") to { m.removeList(l) })) }
                        }
                    }
                    items(l.sources.distinctBy { it.id }, key = { "ms" + l.url + it.id }) { info ->
                        val on = m.pluginOf(l, info) != null
                        val working = store.busy["music:" + l.url + info.id] == true
                        Wide(Mornye.iconOf(info), info.name, listOfNotNull(info.about.takeIf { !info.catalogue }, info.lang?.uppercase(), if (on) tr("Added") else null).joinToString("  ·  "), Modifier, if (info.catalogue) tr("Its songs play from your other sources") else null, end = { if (working) Busy() else Box(Modifier.padding(8.dp)) { Toggle(on) } }) {
                            if (working) return@Wide
                            val p = m.pluginOf(l, info)
                            if (p != null) m.uninstall(p) else scope.launch {
                                store.busy["music:" + l.url + info.id] = true
                                try { m.install(info, l); store.notice = tr("{1} is in Music", info.name) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { store.notice = e.message }
                                finally { store.busy["music:" + l.url + info.id] = false }
                            }
                        }
                    }
                }
            }
            Kind.Websites -> websites(nav, pick)
            Kind.Nuvio -> {
                if (store.saved.nuvio.isEmpty()) item { AddHere(s.kind, nav) }
                if (store.saved.nuvio.isNotEmpty()) item { Txt(tr("Lists"), type.row, Modifier.padding(top = 10.dp)) }
                if (store.saved.nuvio.isNotEmpty()) item(key = " nuvio") { Joined(store.saved.nuvio) { l ->
                    Wide(null, l.name, "", if (s.opened == l.url) Modifier.focusRequester(back) else Modifier,
                        pills = listOfNotNull(Pill(counted(l.scrapers.size, "scraper")), Pill(tr("{1} on", l.scrapers.count { l.on(it) }), good), l.version.ifEmpty { null }?.let { Pill(it) })) { s.opened = l.url; nav.push(Screen.InNuvio(l.url)) }
                } }
                item { Txt(tr("Scrapers find streams for films and series. Every one that is on is asked at each Play, so the fewer, the sooner. Some need a TMDB key of your own."), type.small, Modifier.padding(top = 12.dp), 3) }
                item { Joined(listOf(Unit)) { Pick(tr("TMDB key"), false, note = tr("In Services and keys"), icon = Icons.forward, lead = { SettingIcon(Icons.key, Hue.amber) }) { nav.push(Screen.Setting(Part.Services)) } } }
            }
            Kind.Stremio -> {
                item { LaunchedEffect(Unit) { store.learnAddons() } }
                if (store.saved.addons.isEmpty()) item { AddHere(s.kind, nav) }
                if (store.saved.addons.isNotEmpty()) item { Txt(tr("Added"), type.row, Modifier.padding(top = 10.dp)) }
                if (store.saved.addons.isNotEmpty()) item(key = " addons") { Joined(store.saved.addons) { a ->
                    val gives = if (a.setUpFirst) listOf(tr("Needs setting up")) else listOfNotNull(if (a.catalogs.isNotEmpty()) counted(a.catalogs.size, "catalog") else null, if (a.resources.any { it.name == "stream" }) "streams" else null, if (a.resources.any { it.name == "subtitles" }) "subtitles" else null)
                    // Off, it is kept as it is but not asked for anything: its switch is beside it.
                    Wide(a.logo, a.name, "", if (s.opened == a.base) Modifier.focusRequester(back) else Modifier, dim = a.off, pills = listOfNotNull(if (a.off) Pill(tr("Off")) else null) + gives.map { Pill(it, if (a.setUpFirst) Ink.chili else null) } + listOfNotNull(a.version.ifEmpty { null }?.let { Pill(it) }), end = {
                        // Its settings a press away where it has them, as an extension's are.
                        if (a.configurable) Box(Modifier.background(Ink.well, RoundedCornerShape(20.dp))) { PlayerKey(Icons.settings, tr("Its settings"), 40, Ink.ivory) { s.opened = a.base; store.configureAddon(a) } }
                        Box(Modifier.pressable(16.dp) { store.turnAddon(a) }.padding(8.dp)) { Toggle(!a.off) }
                    }) {
                        nav.sheet = menuOf(a.name, a.version.ifEmpty { null }, listOf(if (a.configurable) Doing(tr("Its settings"), Icons.settings) { s.opened = a.base; store.configureAddon(a) } else null,
                            if (a.catalogs.any { !it.needs } || a.browses) Doing(tr("Arrange rows"), Icons.options) { s.opened = a.base; nav.push(Screen.Shelves(a.base)) } else null,
                            turnDoing(a.off) { store.turnAddon(a) },
                            Doing(tr("Look for changes"), Icons.refresh, 2) { store.addAddon(a.base) },
                            // Its address as Stremio gives it (its settings in it), to keep or to add elsewhere.
                            Doing(tr("Copy link"), Icons.link, 2) { store.notice = if (store.platform.copy(a.base + "/manifest.json")) tr("Link copied") else tr("This device can't copy") },
                            Doing(tr("Remove it"), Icons.bin, danger = true) { store.removeAddon(a) }), note = a.about?.ifBlank { null }) { Logo(a.logo, a.name, 56.dp) }
                    }
                } }
                // The person's groups: add-ons put together as one source on Home.
                if (store.saved.addons.count { a -> a.catalogs.any { !it.needs } } >= 2 || store.prefs.addonGroups.isNotEmpty()) {
                    item(key = " groups") {
                        // The button under the words: on a narrow screen, in a long language, there is no room beside them.
                        Column(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
                            Txt(tr("Groups"), type.row); Txt(tr("Add-ons put together: one source on Home with all their rows, in the order you choose."), type.small, maxLines = 3)
                            Button(tr("New group of add-ons"), Icons.plus) { nav.naming = Naming(addons = true) }
                        }
                    }
                    if (store.prefs.addonGroups.isNotEmpty()) item(key = " addon groups") { Joined(store.prefs.addonGroups) { g ->
                        val names = g.addons.mapNotNull { b -> store.saved.addons.firstOrNull { it.base == b }?.name }
                        Wide(store.saved.addons.firstOrNull { it.base in g.addons }?.logo, g.name, names.joinToString(", ").ifEmpty { tr("No add-ons in it yet") }, if (s.opened == ADDON_GROUP + g.id) Modifier.focusRequester(back) else Modifier) {
                            s.opened = ADDON_GROUP + g.id; nav.push(Screen.Shelves(ADDON_GROUP + g.id))
                        }
                    } }
                }
                item { Txt(tr("Torrents play through a debrid service, or with peers once that is on: both under Settings, Services and keys."), type.small, Modifier.padding(top = 12.dp), 2) }
            }
        }
    } }
    // Just installed from Discover: what now.
    DoneNote(nav, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}

/** Which installed ones are chosen to turn off or on; null while not choosing. */
private class Picking { var keys by mutableStateOf<Set<String>?>(null) }

/** Where a tab has nothing yet: the Add box, large, as its first step (the + at the top opens it too). */
@Composable
private fun AddHere(kind: Kind, nav: Nav) =
    Button(tr("Add"), Icons.plus, Look.Primary, Modifier.padding(top = 14.dp).widthIn(max = 420.dp).fillMaxWidth()) { nav.adding = Adding(kind = kind) }

/** What works, or is in: green, darker in the light room. */
private val good get() = if (Ink.light) Color(0xFF1E8A5F) else Hue.green

/** A word on a row, in a colour where it says something: added, to update, not working. */
internal class Pill(val text: String, val tone: Color? = null)

@Composable
private fun PillTag(p: Pill) {
    val type = LocalType.current; val c = p.tone
    Box(Modifier.background((c ?: Ink.ivory).copy(alpha = if (c == null) .08f else .16f), RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 2.dp)) {
        Txt(p.text, type.small.copy(color = c ?: Ink.mute, fontSize = 11.sp, fontWeight = FontWeight.Bold))
    }
}

/** Rows one under another as one card, as Settings' are: corners at its ends, a line between. */
@Composable
internal fun <T> Joined(all: List<T>, row: @Composable (T) -> Unit) = Column {
    for ((i, x) in all.withIndex()) {
        val end = if (all.size == 1) End.Only else when (i) { 0 -> End.First; all.lastIndex -> End.Last; else -> End.Middle }
        Box(Modifier.overNeighboursWhenLit().parted(i > 0)) { CompositionLocalProvider(LocalEnd provides end) { row(x) } }
    }
}

/**
 * [Joined] for rows there may be thousands of: each is a line of the page's own list, drawn as it comes into sight, one card all the
 * same (what the page leaves between its lines, [gap], is taken back). Every row at once held the window still for seconds.
 */
internal fun <T> LazyListScope.joined(all: List<T>, key: String, gap: Dp = 10.dp, row: @Composable (T) -> Unit) = items(all.size, key = { "$key $it" }, contentType = { key }) { i ->
    val end = if (all.size == 1) End.Only else when (i) { 0 -> End.First; all.lastIndex -> End.Last; else -> End.Middle }
    val takesBack = if (i == all.lastIndex) Modifier else Modifier.layout { m, c -> val p = m.measure(c); layout(p.width, (p.height - gap.roundToPx()).coerceAtLeast(0)) { p.place(0, 0) } }
    Box(takesBack.overNeighboursWhenLit().parted(i > 0)) { CompositionLocalProvider(LocalEnd provides end) { row(all[i]) } }
}

/** The marks of a few of what is added, each a little over the one before. */
@Composable
private fun Faces(all: List<Pair<String?, String>>) = Row(horizontalArrangement = Arrangement.spacedBy((-7).dp)) {
    for ((icon, name) in all) Box(Modifier.background(Ink.raised, RoundedCornerShape(9.dp)).padding(2.dp)) { Logo(icon, name, 24.dp) }
}

@Composable
private fun Wide(icon: String?, name: String, note: String, modifier: Modifier, about: String? = null, dim: Boolean = false, pills: List<Pill> = emptyList(), end: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val type = LocalType.current; val joined = LocalEnd.current
    Row(modifier.fillMaxWidth().pressable(14.dp, inside = joined?.ring, onClick = onClick).background(Ink.raised, joined?.shape ?: RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Box(if (dim) Modifier.alpha(.4f) else Modifier) { Logo(icon, name, 46.dp) }
        Column(Modifier.weight(1f).then(if (dim) Modifier.alpha(.55f) else Modifier)) {
            Txt(name, type.label); if (note.isNotEmpty()) Txt(note, type.small, Modifier.padding(top = 2.dp))
            if (!about.isNullOrBlank()) Txt(about, type.small, Modifier.padding(top = 3.dp), 2)
            if (pills.isNotEmpty()) FlowRow(Modifier.padding(top = 6.dp), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(4.dp)) { for (p in pills) PillTag(p) }
        }
        if (end != null) end() else Icon(Icons.forward, 18.dp, Ink.mute)
    }
}

/** A cup for who keeps a list. */
@Composable
private fun TipButton(modifier: Modifier, onClick: () -> Unit) =
    Box(modifier.background(Ink.well, RoundedCornerShape(20.dp))) { PlayerKey(Icons.coffee, tr("Tip the creator"), 40, if (Ink.light) Color(0xFFA86A00) else Color(0xFFFFDD00), onClick) }

/** Each kind's mark, as Settings' pages have theirs. */
internal val Kind.mark get() = when (this) {
    Kind.CloudStream -> Icons.play to Hue.violet; Kind.Stremio -> Icons.puzzle to Hue.discord; Kind.Nuvio -> Icons.search to Hue.green; Kind.SkyStream -> Icons.cloud to Hue.blue
    Kind.Manga -> Icons.picture to Hue.orange; Kind.Aniyomi -> Icons.sparkle to Hue.pink; Kind.Novels -> Icons.book to Hue.amber; Kind.Mangayomi -> Icons.box to Hue.red; Kind.Vega -> Icons.film to Hue.slate; Kind.Yorin -> Icons.picture to Hue.telegram; Kind.Sora -> Icons.sparkle to Hue.violet; Kind.Aidoku -> Icons.book to Hue.violet; Kind.Kotatsu -> Icons.picture to Hue.green; Kind.Music -> Icons.musicNote to Hue.teal; Kind.Websites -> Icons.globe to Hue.blue
}

/** How many of a kind are in: extensions, add-ons, scrapers on, music sources. */
private fun Store.countOf(k: Kind): Int = when (k) {
    Kind.Stremio -> saved.addons.size
    Kind.Nuvio -> saved.nuvio.sumOf { l -> l.scrapers.count { l.on(it) } }
    Kind.Websites -> websites.all.size
    Kind.Music -> saved.musicLists.sumOf { l -> l.sources.count { music.pluginOf(l, it) != null } }
    else -> installedOf(k).size
}
/** The extensions of a kind that are installed, from every list and none. */
private fun Store.installedOf(k: Kind): List<Installed> { val manga = k == Kind.Manga; val anime = k == Kind.Aniyomi; val sky = k == Kind.SkyStream; val novel = k == Kind.Novels; val myo = k == Kind.Mangayomi; val vega = k == Kind.Vega; val yorin = k == Kind.Yorin; val sora = k == Kind.Sora; val aidoku = k == Kind.Aidoku; val kotatsu = k == Kind.Kotatsu
    return saved.installed.filter { i -> (if (i.info.hostNovel) novel else if (i.info.kotatsu) kotatsu else !kotatsu && ((i.info.tvTypes == listOf(MangaParts.KIND)) == manga || myo || yorin || sora || aidoku) && i.sources.any { it.novel } == novel) && i.info.anime == anime && i.sources.any { it.sky } == sky && (i.info.myo != null && !i.info.yorin && !i.info.sora) == myo && i.info.yorin == yorin && i.info.sora == sora && i.info.aidoku == aidoku && i.sources.any { it.vega } == vega }
}

/**
 * Choosing several extensions or websites (Select on the Installed tab): how many are chosen, all or none, and turned off or on
 * again at once. Off, one stays installed and synced but shows nowhere and isn't asked at a Play; what was saved from it still opens.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TurnBar(sites: Boolean, all: List<Pair<String, Boolean>>, picked: Set<String>, set: (Set<String>?) -> Unit, turn: (Set<String>, Boolean) -> Unit) {
    val type = LocalType.current; val store = LocalStore.current
    val chosen = all.filter { it.first in picked }; val n = chosen.size; val every = n == all.size
    val on = chosen.filter { !it.second }.map { it.first }.toSet(); val off = chosen.filter { it.second }.map { it.first }.toSet()
    fun said(k: Int) = counted(k, if (sites) "website" else "extension")
    Column(Modifier.padding(top = 10.dp).widthIn(max = 900.dp).fillMaxWidth().background(Ink.card, RoundedCornerShape(16.dp)).border(1.dp, Ink.line, RoundedCornerShape(16.dp)).padding(start = 6.dp, end = 8.dp, top = 6.dp, bottom = 10.dp), Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            PlayerKey(Icons.close, tr("Cancel"), 40, Ink.ivory) { set(null) }
            Txt(if (n > 0) tr("{1} selected", n) else if (sites) tr("Choose websites") else tr("Choose extensions"), type.label, Modifier.weight(1f), 2)
            Button(if (every) tr("Select none") else tr("Select all")) { set(if (every) emptySet() else all.map { it.first }.toSet()) }
        }
        FlowRow(Modifier.padding(start = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(tr("Turn off"), Icons.close, enabled = on.isNotEmpty()) { turn(on, true); store.notice = tr("{1} turned off", said(on.size)); set(null) }
            Button(tr("Turn on"), Icons.check, enabled = off.isNotEmpty()) { turn(off, false); store.notice = tr("{1} turned on", said(off.size)); set(null) }
        }
        Txt(tr("Off, they stay installed and synced but show nowhere and aren't asked for streams. What you saved from them still opens."), type.small, Modifier.padding(start = 6.dp, end = 6.dp), 3)
    }
}

/** A line to choose, while choosing: its mark, its name, and a tick where it is chosen. */
@Composable
private fun PickLine(icon: String?, name: String, note: String, off: Boolean, chosen: Boolean, onClick: () -> Unit) =
    Wide(icon, name, note, Modifier, dim = off, pills = listOfNotNull(if (off) Pill(tr("Off")) else null), end = { PickTick(chosen) }, onClick = onClick)
@Composable
private fun PickTick(chosen: Boolean) =
    Box(Modifier.size(30.dp).background(if (chosen) Ink.pandan else Ink.base, RoundedCornerShape(15.dp)).border(if (chosen) 0.dp else 1.5.dp, Ink.line, RoundedCornerShape(15.dp)), Alignment.Center) {
        if (chosen) Icon(Icons.check, 16.dp, Ink.on)
    }

/** At the top of Installed, for who hasn't turned on Find sources added twice: how many there are, a way to compare and remove them, and to close it for good. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TwiceNotice(n: Int, compare: () -> Unit, hide: () -> Unit) {
    val title = tr("{1} added twice", counted(n, "source")); val about = tr("The same source from more than one list. Choose the copies to remove.")
    val keys = @Composable { Button(tr("Compare them"), Icons.forward, Look.Primary, onClick = compare); Button(tr("Hide"), look = Look.Quiet, onClick = hide) }
    // The buttons beneath the words on a phone, where both have no room beside them.
    if (LocalWide.current) StatusCard(title, about, Health.Waiting, Modifier.padding(top = 10.dp)) { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { keys() } }
    else Column(Modifier.padding(top = 10.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(20.dp)).border(1.dp, Ink.line, RoundedCornerShape(20.dp)).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Column { Txt(title, LocalType.current.label.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), maxLines = 3); Txt(about, LocalType.current.small, Modifier.padding(top = 3.dp), 5) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { keys() }
    }
}

/** One copy of a source added twice, to choose ([SameSourcesScreen]): the list it is from, its site, how old it is, and what speaks for or against it. */
@Composable
internal fun CopyLine(i: Installed, list: String, site: String?, age: String, newest: Boolean, used: Boolean, health: Store.Health?, chosen: Boolean, onClick: () -> Unit) =
    Wide(i.info.iconUrl?.replace("%size%", "128"), list, site.orEmpty(), Modifier, age, pills = listOfNotNull(if (newest) Pill(tr("Newest"), good) else null, if (used) Pill(tr("In use"), Ink.pandan) else null,
        when (health) { Store.Health.Broken -> Pill(tr("Not working"), Ink.chili); Store.Health.Working -> Pill(tr("Working"), good); Store.Health.Slow -> Pill(tr("Working, but slow")); Store.Health.Partly -> Pill(tr("Partly working")); else -> null }), end = { PickTick(chosen) }, onClick = onClick)

@Composable
private fun KindChip(k: Kind, n: Int, on: Boolean, onClick: () -> Unit) {
    val type = LocalType.current; val (icon, hue) = k.mark
    Row(Modifier.pressable(14.dp, onClick = onClick).background(if (on) Ink.ivory else Ink.raised, RoundedCornerShape(14.dp)).height(40.dp).padding(start = 7.dp, end = 13.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        HueTile(icon, hue, 26.dp)
        Txt(k.label, type.small.copy(color = if (on) Ink.base else Ink.ivory, fontWeight = FontWeight.Bold))
        if (n > 0) Txt(n.toString(), type.small.copy(color = if (on) Ink.base.copy(alpha = .6f) else Ink.mute, fontSize = 11.sp))
    }
}

/** One list: find in it, by name, language and whether it is added. */
@Composable
fun ListScreen(s: Screen.InList, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val repo = store.saved.repos.firstOrNull { it.url == s.url } ?: return LaunchedEffect(Unit) { nav.leave(s) }
    val edge = if (wide) 56.dp else 20.dp
    // Kept on the screen, not remembered: an extension's settings opened over it come back to the same chip, search and place.
    val typed = s.typed
    var language by s::language
    var mine by s::mine
    // Inside a private space, only those marked NSFW (Discover's own chip).
    var nsfwOnly by s::nsfwOnly
    val first = remember { FocusRequester() }
    val have = store.installedOf(repo).associateBy { it.info.internalName }
    fun code(p: PluginInfo) = p.language?.split('-', '_')?.firstOrNull()?.lowercase()?.ifEmpty { null } ?: "other"
    val codes = remember(repo) { repo.plugins.groupingBy(::code).eachCount().entries.sortedByDescending { it.value }.map { it.key } }
    val q = typed.text.toString().trim().lowercase()
    val adult = store.adult
    // What can be had from it here, and how many of each language: said on its chips.
    val offered = repo.plugins.filter { p -> (Directory.offered(repo.url, p) || p.internalName in have) && (adult || !p.forAdults || p.internalName in have) }
    val byCode = offered.groupingBy(::code).eachCount()
    val shown = repo.plugins.filter { p -> (Directory.offered(repo.url, p) || p.internalName in have) && (adult || !p.forAdults || p.internalName in have) && (language == null || code(p) == language) && (!mine || p.internalName in have) && (!adult || !nsfwOnly || p.forAdults) && (q.isEmpty() || q in p.name.lowercase() || q in p.internalName.lowercase()) }
    val columns = if (wide) 2 else 1
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { store.findTips() }
    LaunchedEffect(Unit) { store.readChecks() }
    LaunchedEffect(Unit) { store.scope.launch { store.look(repo) } }
    // Closing what one of them opened comes back to it.
    var pressed by s::pressed
    val back = remember { FocusRequester() }
    // Back from the settings of one of them: on it again, else on the search.
    if (store.platform.keys) LaunchedEffect(Unit) { if (pressed == null || !back.take()) first.take() }
    if (store.platform.keys) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; back.take() } } }
    Column(Modifier.fillMaxSize().ground().clearOfTop()) {
        // Stays put: only what is below it scrolls.
            val buttons = @Composable {
                val newer = have.values.count { store.newer(it, repo) != null }
                if (newer > 0) Button(tr("Update {1}", newer), null, Look.Primary) { store.updateAll(repo) }
                // All of those shown: the whole list, or a language's, or what was searched for.
                val adding = store.adding
                val more = store.toAdd(repo, shown)
                val added = shown.filter { it.internalName in have }
                if (adding != null) Row(Modifier.height(46.dp).padding(horizontal = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Busy(); Txt(tr("Adding {1} of {2}", minOf(adding.first + 1, adding.second), adding.second), type.label) }
                else if (more.isNotEmpty()) Button(tr("Add all {1}", more.size), Icons.plus) {
                    nav.sheet = Sheet(tr("Add {1} from {2}?", counted(more.size, "extension"), repo.name), tr("They are added one after another. Those marked down are left out."), listOf(tr("Not now") to {}, tr("Add them") to { store.installAll(repo, more); Unit }))
                }
                if (adding == null && added.size > 1) Button(tr("Remove all {1}", added.size), look = Look.Quiet) {
                    nav.sheet = Sheet(tr("Remove {1}?", counted(added.size, "extension")), null, listOf(tr("Keep them") to {}, tr("Remove them") to { store.removeAll(repo, added); Unit }))
                }
                val tip = store.tipOf(repo)
                if (tip != null) Button(tr("Tip the creator"), Icons.coffee) { scope.launch { if (!store.showSupport(repo)) nav.tip = tr("Buy the creator of {1} a coffee", repo.name) to tip } }
                Button(tr("Remove list"), look = Look.Danger) {
                    nav.sheet = Sheet(tr("Remove {1}?", repo.name), if (have.isEmpty()) null else tr("{1} of its extensions are added.", have.size), listOfNotNull(
                        tr("Keep it") to {},
                        if (have.isNotEmpty()) tr("Remove it and its extensions") to { nav.pop(); store.removeRepo(repo, true); Unit } else null,
                        (if (have.isEmpty()) tr("Remove it") else tr("Remove only the list")) to { nav.pop(); store.removeRepo(repo, false); Unit },
                    ))
                }
            }
            val named = @Composable { m: Modifier -> Column(m) {
                Txt(repo.name, type.title); Txt(counted(repo.plugins.size, "extension") + tr("  ·  {1} added", have.size), type.small, Modifier.padding(top = 3.dp))
                repo.description?.let { Txt(it, type.small, Modifier.padding(top = 4.dp), 2) }
            } }
            Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, top = 24.dp, bottom = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                BackKey(nav)
                Logo(repo.iconUrl, repo.name, 56.dp)
                named(Modifier.weight(1f))
                if (wide) buttons()
            }
            if (!wide) Row(Modifier.padding(start = edge, end = edge, bottom = 6.dp).scrollsAcross(), Arrangement.spacedBy(10.dp)) { buttons() }
        Margins(70.dp, 70.dp) { val barred = s.scrolled; LazyColumn(Modifier.weight(1f).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(edge, 8.dp, edge, 100.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Field(typed, tr("Find an extension"), Modifier.widthIn(max = 620.dp).fillMaxWidth().focusRequester(first)) {} }
        item {
            Margins(24.dp, 24.dp) { val drag = rememberLazyListState(); LazyRow(state = drag, modifier = Modifier.mouseDrags(drag).padding(vertical = 6.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(6.dp)) {
                item { Chip(tr("All"), language == null && !mine && !nsfwOnly, count = offered.size) { language = null; mine = false; nsfwOnly = false } }
                item { Chip(tr("Added"), mine, count = have.size) { mine = !mine } }
                val adults = offered.count { it.forAdults }
                if (adult && adults > 0) item { Chip(tr("NSFW only"), nsfwOnly, count = adults) { nsfwOnly = !nsfwOnly } }
                if (codes.size > 1) items(codes) { c -> Chip(languageName(c), language == c, count = byCode[c] ?: 0) { language = if (language == c) null else c } }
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
            if (have == null && p.dart) store.notice = tr("{1} is written in Dart, which Streamlah can't run", p.name)
            else if (have == null && p.status == 0) store.notice = tr("Its makers marked {1} as down", p.name)
            else if (have != null) nav.sheet = menuOf(p.name, null, listOf(if (newer != null) Doing(tr("Update it"), Icons.refresh) { store.updateAll(repo) } else null,
                if (store.prefs.categories && store.homeSources.any { s -> have.sources.any { it.id == s.id } }) Doing(tr("Where it shows"), Icons.compass) { nav.adding = Adding(placing = listOf(have.key)) } else null, if (have.hasSettings) Doing(tr("Its settings"), Icons.settings) { if (repo.manga || repo.myo || repo.vega || repo.yorin || repo.aidoku) nav.push(Screen.SourceSettings(have.key)) else store.openSettings(have); Unit } else null, if (have.path in store.platform.notes) Doing(tr("Support"), Icons.coffee) { store.platform.showNotes(have.path) } else null,
                turnDoing(have.off) { store.turnExtensions(listOf(have.key), !have.off) }, moveDoing(store, nav, p.name, have.sources.mapTo(HashSet()) { it.id }), Doing(tr("Remove it"), Icons.bin, danger = true) { store.removeExtension(have) }), main = newer != null, note = p.description?.ifBlank { null }) { Logo(p.iconUrl?.replace("%size%", "128"), p.name, 56.dp) }
            else store.toggleInstall(p, repo)
        }.background(Ink.raised, RoundedCornerShape(14.dp)).heightIn(min = 70.dp).padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        // Turned off: dim, and said first.
        val off = have?.off == true
        Box(if (off) Modifier.alpha(.4f) else Modifier) { Logo(p.iconUrl?.replace("%size%", "128"), p.name, 42.dp) }
        Column(Modifier.weight(1f)) {
            Txt(p.name, if (p.status == 0 || p.dart || off) type.label.copy(color = Ink.mute) else type.label)
            // Added, and one of its sources found not working (Check sources): said first, in red.
            val broken = have != null && have.sources.any { x -> store.notWorking(x.id) }
            // Checked: a dot before what it is, green where it works, red where it doesn't.
            val working = !broken && have != null && have.sources.any { x -> store.checks[x.id]?.let { (it.health == Store.Health.Working || it.health == Store.Health.Slow) && !it.running } == true }
            val said = if (broken) type.small.copy(color = Ink.chili) else type.small
            Row(verticalAlignment = Alignment.CenterVertically) {
            if (broken || working) Box(Modifier.padding(end = 6.dp).size(7.dp).background(if (broken) Ink.chili else good, RoundedCornerShape(4.dp)))
            Txt(listOfNotNull(if (off) tr("Off") else null, if (broken) tr("Not working") else null, if (p.dart) tr("Can't run here") else if (p.status == 0) tr("Down") else if (newer != null) tr("Update") else null, if (p.forAdults) "NSFW" else null, p.language?.uppercase(), p.tvTypes?.filter { !it.equals("NSFW", true) }?.take(3)?.joinToString(", ") { typeName(it) }?.ifEmpty { null }).joinToString("  ·  "), said, Modifier.weight(1f, fill = false).alignByBaseline().padding(top = 2.dp))
            // Its version, by itself so that a long line before it is cut and not this: the one added, and the one an update brings.
            val now = repo.versionShown(have?.info ?: p); val next = newer?.let(repo::versionShown)?.takeIf { it != now }
            listOfNotNull(now, next).joinToString(" → ").ifEmpty { null }?.let { Txt("  ·  $it", said, Modifier.alignByBaseline().padding(top = 2.dp)) }
            }
            // Installed: the categories it shows in, each in its colour; none, said ("Where it shows" changes it).
            if (have != null && store.prefs.categories) {
                val mine = store.homeSources.filter { s -> have.sources.any { it.id == s.id } }
                if (mine.isNotEmpty()) {
                    val shows = mine.flatMap { store.prefs.mediaOf(it) }.toSet().sortedBy { it.ordinal }
                    Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(5.dp)) {
                        if (shows.isEmpty()) Txt(tr("Hidden everywhere"), type.small.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold))
                        for (m in shows.take(3)) Box(Modifier.background(m.color.copy(alpha = .18f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp)) { Txt(m.label, type.small.copy(color = m.color, fontSize = 11.sp, fontWeight = FontWeight.Bold)) }
                    }
                }
            }
        }
        // Its settings a press away, and seen to be there; removing stays behind the row's own press.
        if (have?.hasSettings == true) Box(Modifier.background(Ink.well, RoundedCornerShape(20.dp))) { PlayerKey(Icons.settings, tr("Its settings"), 40, Ink.ivory) { onPress(p.internalName); if (repo.manga || repo.myo || repo.vega || repo.yorin || repo.aidoku) nav.push(Screen.SourceSettings(have.key)) else store.openSettings(have) } }
        if (store.busy[repo.url + p.internalName] == true) Busy()
        // Added: a bin, as pressing it takes it out at once (issue 65: a tick didn't say so). The notice it leaves puts it back, its settings with it.
        else if (have != null) Box(Modifier.background(Ink.well, RoundedCornerShape(20.dp))) {
            PlayerKey(Icons.bin, tr("Remove it"), 40, Ink.ivory) { onPress(p.internalName); store.removeExtension(have) }
        }
        // One that can't run here has nothing to add.
        else if (!p.dart) Box(Modifier.size(40.dp).background(Ink.well, RoundedCornerShape(20.dp)), Alignment.Center) { Icon(Icons.plus, 18.dp, Ink.ivory) }
    }
}

/** A Nuvio list's scrapers, each on or off. */
@Composable
fun NuvioScreen(s: Screen.InNuvio, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val l = store.saved.nuvio.firstOrNull { it.url == s.url } ?: return LaunchedEffect(Unit) { nav.leave(s) }
    val edge = if (wide) 56.dp else 20.dp
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    Column(Modifier.fillMaxSize().ground().clearOfTop()) {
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
        if (!wide) Row(Modifier.padding(start = edge, end = edge, bottom = 6.dp).scrollsAcross(), Arrangement.spacedBy(10.dp)) {
            Button(tr("All on"), modifier = Modifier.focusRequester(first)) { store.turnAll(l, true) }
            Button(tr("All off")) { store.turnAll(l, false) }
            if (store.busy["nuvio"] == true) Busy() else Button(tr("Refresh")) { store.addNuvio(l.url) }
            Button(tr("Remove list"), look = Look.Quiet) { nav.sheet = Sheet(tr("Remove {1}?", l.name), null, listOf(tr("Keep it") to {}, tr("Remove it") to { nav.pop(); store.removeNuvio(l); Unit })) }
        }
        // In the order they are asked: those the person put first, then the best as they have done here (Store.scraperOrder).
        // Held, one is arranged as the planner's page is (Arrange.kt): those up to the last moved are the person's from then on.
        val tallies by produceState(emptyMap<String, Tally>(), l, store.worked) { value = store.scraperTallies(l) }
        val ordered by produceState(l.scrapers, l, tallies) { value = store.scraperOrder(l.scrapers.map { l to it }, "").map { it.second } }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val columns = if (wide) 2 else 1
            val w = (minOf(maxWidth, 1100.dp) - edge * 2 - 10.dp * (columns - 1)) / columns
            val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
            val arr = rememberGridArranging(grid, columns, w, 10.dp, 10.dp, { ordered.map { it.id } }) { store.pinScrapers(l, ordered.map { it.id }, it) }
            val moving = arr.moving
            val shown = arr.shown(ordered) { it.id }
            Column {
                Row(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 4.dp).heightIn(min = 40.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Txt(if (moving != null) tr("Drag it anywhere, or use the arrows") else tr("Asked best first: hold one to move it"), type.small, Modifier.weight(1f), 2)
                    if (moving != null) Button(tr("Done"), Icons.check, Look.Primary) { arr.done() }
                    else if (l.pinned.isNotEmpty()) Button(tr("Back to smart order"), Icons.refresh) { store.unpinScrapers(l) }
                }
                Margins(70.dp, 70.dp) { LazyVerticalGrid(GridCells.Fixed(columns), Modifier.widthIn(max = 1100.dp).scrollBar(grid).focusGroup(), grid, contentPadding = PaddingValues(edge, 8.dp, edge, 100.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    gridItemsIndexed(shown, key = { _, x -> x.id }) { i, x ->
                        val me = x.id == moving
                        Box(arranged(arr, x.id, Unit).width(w)) {
                            Row(Modifier.fillMaxWidth().pressable(14.dp, onLong = { arr.hold(x.id) }) { if (moving == null) store.turn(l, x) else if (me) arr.done() else arr.moving = x.id }
                                .background(Ink.raised, RoundedCornerShape(14.dp)).then(if (me) Modifier.border(2.dp, Ink.pandan, RoundedCornerShape(14.dp)) else Modifier).height(70.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                // Its place in the order: the first lit in the accent.
                                Box(Modifier.size(26.dp).background(if (i == 0) Ink.pandan else Ink.base, RoundedCornerShape(8.dp)), Alignment.Center) {
                                    Txt((i + 1).toString(), type.small.copy(color = if (i == 0) Ink.on else Ink.ivory, fontWeight = FontWeight.Black, fontSize = 12.sp))
                                }
                                Logo(x.logo, x.name, 40.dp)
                                Column(Modifier.weight(1f)) {
                                    Txt(x.name, type.label)
                                    val tried = store.tested[l.url + "|" + x.id]
                                    val t = tallies[x.id]
                                    val how = when {
                                        t == null || t.asked == 0 -> tr("Not tried yet")
                                        t.asked >= 3 && t.gave == 0 -> tr("Hasn't found anything lately")
                                        t.played > 0 -> tr("Found streams {1} of {2}, played {3}", t.gave, t.asked, t.played)
                                        else -> tr("Found streams {1} of {2}", t.gave, t.asked)
                                    }
                                    Txt(tried ?: listOfNotNull(if (x.id in l.pinned) tr("Your place") else null, how).joinToString("  ·  "), type.small.copy(color = if (t != null && t.asked >= 3 && t.gave == 0) Ink.said(Hue.amber) else Ink.mute), Modifier.padding(top = 2.dp))
                                }
                                val on = l.on(x); Txt(if (on) tr("On") else tr("Off"), type.small.copy(color = if (on) Ink.pandan else Ink.mute))
                                // Its own settings, only where its list says it has them (or some are set), as a Stremio add-on's.
                                if (x.settings || x.id in l.values) Box(Modifier.pressable(20.dp) { nav.push(Screen.InScraper(l.url, x.id)) }.size(40.dp).background(Ink.well, RoundedCornerShape(20.dp)), Alignment.Center) {
                                    Icon(Icons.settings, 18.dp, if (x.id in l.values) Ink.pandan else Ink.mute)
                                }
                            }
                            ArrangeArrows(arr, x.id)
                        }
                    }
                } }
            }
        }
    }
}

/** One scraper: on or off, a try of it on a well known title, and the settings it describes for itself. */
@Composable
fun ScraperScreen(s: Screen.InScraper, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val l = store.saved.nuvio.firstOrNull { it.url == s.url }; val x = l?.scrapers?.firstOrNull { it.id == s.id }
    if (l == null || x == null) return LaunchedEffect(Unit) { nav.leave(s) }
    val edge = if (wide) 56.dp else 20.dp
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    val k = l.url + "|" + x.id
    // What it describes, read once; null while it is asked.
    var form by remember { mutableStateOf<Result<List<ScraperField>>?>(null) }
    var asked by remember { mutableIntStateOf(0) }
    LaunchedEffect(asked) { form = null; form = store.scraperForm(l, x) }
    val fields = form?.getOrNull().orEmpty()
    // What is changed, until it is saved; text in boxes of its own.
    val draft = remember(fields) { mutableStateMapOf<String, JsonElement>().apply { for (f in fields) if (f.key.isNotEmpty()) (l.values[x.id]?.get(f.key) ?: f.default)?.let { put(f.key, it) } } }
    val texts = remember(fields) { mutableMapOf<String, TextFieldState>() }
    fun textOf(f: ScraperField) = texts.getOrPut(f.key) { TextFieldState((draft[f.key] as? JsonPrimitive)?.contentOrNull.orEmpty()) }
    fun save() {
        val out = buildJsonObject {
            for (f in fields) when (f.type) {
                "text" -> put(f.key, textOf(f).text.toString().trim())
                "number" -> textOf(f).text.toString().trim().let { t -> t.toLongOrNull()?.let { put(f.key, it) } ?: t.toDoubleOrNull()?.let { put(f.key, it) } }
                "toggle", "select" -> draft[f.key]?.let { put(f.key, it) }
            }
        }
        store.setScraper(l, x, out); store.notice = tr("Saved")
    }
    val busy = store.busy["test:$k"] == true; val tried = store.tested[k]
    // Its lines in groups, each under the header before it.
    val groups = remember(fields) { fields.fold(mutableListOf<Pair<String?, MutableList<ScraperField>>>()) { a, f -> if (f.type == "header") a += f.label to mutableListOf() else { if (a.isEmpty()) a += null to mutableListOf(); a.last().second += f }; a }.filter { it.second.isNotEmpty() } }
    val settable = fields.any { it.key.isNotEmpty() }
    Column(Modifier.fillMaxSize().ground().clearOfTop()) {
        Margins(70.dp, 70.dp) { val barred = rememberLazyListState(); LazyColumn(Modifier.weight(1f).fillMaxWidth().scrollBar(barred), barred, contentPadding = PaddingValues(edge, 24.dp, edge, 32.dp)) {
            item {
                Row(Modifier.widthIn(max = 760.dp).fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    BackKey(nav)
                    Logo(x.logo, x.name, 52.dp)
                    Column(Modifier.weight(1f)) { Txt(x.name, type.title); Txt(listOfNotNull(l.name, x.version.ifEmpty { null }?.let { "v$it" }).joinToString("  ·  "), type.small, Modifier.padding(top = 3.dp)) }
                }
            }
            if (x.about != null) item { Txt(x.about, type.small, Modifier.widthIn(max = 760.dp).padding(top = 14.dp), 4) }
            item {
                Card(Modifier.padding(top = 20.dp)) {
                    val on = l.on(x)
                    Line(tr("Asked at each Play"), null, Modifier.focusRequester(first), { store.turn(l, x) }) { Knob(on) }
                    Rule()
                    Line(tr("Try it"), tried ?: tr("Looks for streams for The Matrix, or Breaking Bad's first episode, with these settings"), onClick = { if (!busy) store.testScraper(l, x) },
                        noteColour = when (store.testFound[k]) { null -> Ink.mute; true -> Ink.pandan; false -> Ink.chili }) {
                        if (busy) Busy() else Box(Modifier.size(34.dp).background(Ink.pandan, RoundedCornerShape(17.dp)), Alignment.Center) { Icon(Icons.play, 16.dp, Ink.on) }
                    }
                }
            }
            when {
                form == null -> item { Row(Modifier.padding(top = 26.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Busy(); Txt(tr("Asking it for its settings…"), type.small) } }
                form!!.isFailure -> item { Card(Modifier.padding(top = 26.dp)) { Line(tr("It didn't give its settings. Try again"), form!!.exceptionOrNull()?.message, onClick = { asked++ }) { Icon(Icons.refresh, 18.dp, Ink.mute) } } }
                // Its list may say it has settings when its code has none: that is said, so they aren't looked for here.
                !settable -> item { Txt(if (x.settings) tr("{1} lists settings for it, but it has none yet.", l.name) else tr("It has no settings of its own."), type.small, Modifier.padding(top = 26.dp, start = 4.dp), 2) }
                else -> items(groups.size) { g ->
                    val (head, lines) = groups[g]
                    Column(Modifier.padding(top = 26.dp)) {
                        Txt(capitals(head ?: tr("Settings")), type.small.copy(color = Ink.mute, letterSpacing = androidx.compose.ui.unit.TextUnit(1.2f, androidx.compose.ui.unit.TextUnitType.Sp)), Modifier.padding(start = 4.dp, bottom = 8.dp))
                        Card {
                            lines.forEachIndexed { i, f ->
                                if (i > 0) Rule()
                                when (f.type) {
                                    "info" -> Txt(listOfNotNull(f.label.ifEmpty { null }, f.about).joinToString("\n"), type.small, Modifier.padding(16.dp), 6)
                                    "toggle" -> { val on = (draft[f.key] as? JsonPrimitive)?.let { it.booleanOrNull ?: (it.contentOrNull == "true") } ?: false
                                        Line(f.label, f.about, onClick = { draft[f.key] = JsonPrimitive(!on) }) { Knob(on) } }
                                    "select" -> { val now = (draft[f.key] as? JsonPrimitive)?.contentOrNull; val at = f.options.indexOfFirst { it.second == now }
                                        Line(f.label, f.about, onClick = { nav.sheet = Sheet(f.label, f.about, f.options.map { o -> o.first to { draft[f.key] = JsonPrimitive(o.second) } }, at) }) {
                                            Txt(f.options.getOrNull(at)?.first ?: "", type.small.copy(color = Ink.pandan)); Icon(Icons.forward, 14.dp, Ink.mute)
                                        } }
                                    else -> Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                        Txt(f.label, type.label, Modifier.padding(bottom = 10.dp))
                                        Field(textOf(f), f.hint ?: "", Modifier.fillMaxWidth(), ImeAction.Done, numeric = f.type == "number", most = 12, hidden = f.secret, ground = Ink.well) { }
                                        if (f.about != null) Txt(f.about, type.small, Modifier.padding(top = 8.dp), 3)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } }
        // Saving stays at hand however long the settings are.
        if (settable && form?.isSuccess == true) Box(Modifier.fillMaxWidth().then(if (Ink.glass) Modifier.groundHere() else Modifier.background(Ink.panel)).padding(horizontal = edge, vertical = 12.dp)) {
            Row(Modifier.widthIn(max = 760.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp, Alignment.End), Alignment.CenterVertically) {
                Button(tr("Back to as it came"), look = Look.Quiet) { store.setScraper(l, x, JsonObject(emptyMap())); asked++ }
                Button(tr("Save"), look = Look.Primary) { save() }
            }
        }
    }
}

/** Lines that belong together, in one card. */
@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.widthIn(max = 760.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(16.dp)), content = content)

@Composable
private fun Rule() = Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(1.dp).background(Ink.line))

/** One line of a card: what it is, a word on it, and what it is set to at its end. */
@Composable
private fun Line(name: String, note: String?, modifier: Modifier = Modifier, onClick: () -> Unit, noteColour: Color = Ink.mute, end: @Composable RowScope.() -> Unit) {
    val type = LocalType.current
    Row(modifier.fillMaxWidth().pressable(16.dp, onClick = onClick).heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Txt(name, type.label); if (note != null) Txt(note, type.small.copy(color = noteColour), Modifier.padding(top = 3.dp), 3) }
        end()
    }
}

/** A switch, as it is set. */
@Composable
private fun Knob(on: Boolean) = Box(Modifier.size(46.dp, 28.dp).background(if (on) Ink.pandan else Ink.line, RoundedCornerShape(14.dp)).padding(3.dp), if (on) Alignment.CenterEnd else Alignment.CenterStart) {
    Box(Modifier.size(22.dp).background(if (on) Ink.on else Ink.mute, RoundedCornerShape(11.dp)))
}
/** An added website pressed: opened by the big button, then what it is called and its sign-in, then looking at it again and its reports, then turned off or, last and in red, taken away. */
internal fun websiteSheet(w: MediaServer, store: Store, nav: Nav): Sheet {
    val signed = store.websites.signedIn[w.id] == true; val opens = w.site?.tvBox != true
    return menuOf(w.shown, hostIn(w.address) ?: w.address, listOf(
        if (opens) Doing(tr("Open the site"), Icons.globe) { nav.push(Screen.Site(w.address)) } else null,
        Doing(tr("Rename"), Icons.edit) { nav.naming = Naming(w.id, site = true) },
        // A members' site: signed in to in the app's browser, its titles read as the person's then (on every device).
        if (store.platform.visits) Doing(if (signed) tr("Sign in again") else tr("Sign in"), Icons.key) { store.websites.signIn(w) } else null,
        if (signed) Doing(tr("Sign out"), Icons.lock) { store.websites.signOut(w) } else null,
        Doing(tr("Look at it again"), Icons.refresh, 2) { store.websites.look(w.address)?.let { store.notice = it } },
        Doing(tr("Send report"), Icons.share, 2) { askToSend(nav) { store.websites.send(w) } },
        Doing(tr("Save diagnostic report"), Icons.paper, 2) { store.websites.report(w) },
        Doing(if (w.off) tr("Turn on") else tr("Turn off"), Icons.power, 3, if (w.off) null else tr("Kept, but not used until you turn it on")) { store.turnWebsites(listOf(w.id), !w.off) },
        Doing(tr("Remove it"), Icons.bin, danger = true) { offerServerRemoval(w, store, nav) },
    ), main = opens) { Logo(w.site?.icon, w.shown, 56.dp) }
}

/**
 * Websites by their address: one looked at step by step as it is added (the steps shown as they go, Back stopping it), then
 * kept as a source where its titles were found, else as a site to open in the app's browser; those added under it.
 */
private fun LazyListScope.websites(nav: Nav, pick: Picking) {
    item(key = " site looking") {
        val store = LocalStore.current; val l = store.websites.looking
        if (l != null) Looking(l, nav)
    }
    item(key = " sites") {
        val store = LocalStore.current; val type = LocalType.current; val all = store.websites.all
        if (all.isEmpty()) Column { Txt(tr("Paste a site's address: Streamlah looks for its search, rows, episodes and video. Where it finds them, the site is a source as any other; where not, it opens in the app's browser, with its ads and pop-ups blocked. Streamlah doesn't make or check these sites: what they show is their makers' to answer for."), type.body, Modifier.padding(top = 10.dp), 6)
            if (store.websites.looking == null) AddHere(Kind.Websites, nav) }
        else Column(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
            val picked = pick.keys
            if (picked != null) {
                TurnBar(true, all.map { it.id to it.off }, picked, { pick.keys = it }) { k, off -> store.turnWebsites(k, off) }
                Joined(all) { w -> PickLine(w.site?.icon, w.shown, hostIn(w.address) ?: w.address, w.off, w.id in picked) { pick.keys = if (w.id in picked) picked - w.id else picked + w.id } }
                return@Column
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Txt(tr("Added"), type.row, Modifier.weight(1f))
                // Several turned off or on at once, kept.
                Button(tr("Select"), Icons.check) { pick.keys = emptySet() }
            }
            Joined(all) { w ->
                val map = w.site ?: SiteMap()
                Wide(map.icon, w.shown, hostIn(w.address) ?: w.address, Modifier, dim = w.off, pills = listOfNotNull(if (w.off) Pill(tr("Off")) else null, if (map.tvBox) Pill(tr("TVBox link")) else null, if (map.works) Pill(tr("Works as a source"), good) else Pill(tr("Browse only")), if (store.websites.signedIn[w.id] == true) Pill(tr("Signed in"), good) else null, if (map.rendered) Pill(tr("Read after it loads")) else null),
                    end = { PlayerKey(Icons.edit, tr("Rename"), 40, Ink.ivory) { nav.naming = Naming(w.id, site = true) } }) {
                    nav.sheet = websiteSheet(w, store, nav)
                }
            }
        }
    }
}

/**
 * A website as it is looked at, in one card: the site's icon and name (the pencil renames it), a thin line of how far it has
 * come, its steps as lines of one group, and once all are done what it is, said big, with one main button for it.
 * Reports only where something wasn't found, quiet after it.
 */
@Composable
internal fun Looking(l: WebsiteKeeper.Looking, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val scope = rememberCoroutineScope()
    store.platform.BackHandler(true) { store.websites.stopLooking() }
    val map = l.map
    val updating = store.websites.updating(l)
    var naming by remember(l) { mutableStateOf(false) }
    val main = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(l, map == null) { main.take() }
    Column(Modifier.padding(top = 10.dp).widthIn(max = 560.dp).fillMaxWidth().background(Ink.card, RoundedCornerShape(24.dp)).border(1.dp, Ink.line, RoundedCornerShape(24.dp)).padding(20.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val name = l.name.text.toString().ifBlank { if (l.box) TvBox.nameFor(l.address) else siteName(l.address) }
            Logo(map?.icon, name, 44.dp)
            Column(Modifier.weight(1f)) {
                // The name it goes by, the site's own to start with: one added already keeps its own (its titles are kept under it).
                if (naming && !updating) Field(l.name, store.websites.nameOf(l.address, map), Modifier.fillMaxWidth(), ImeAction.Done, most = 1) { naming = false }
                else Txt(name, type.row, maxLines = 2)
                Txt(if (l.box) l.address.substringAfter("://") else hostIn(l.address) ?: l.address, type.small, Modifier.padding(top = 2.dp), 1)
            }
            PlayerKey(if (naming) Icons.check else Icons.edit, tr("Rename"), 40, Ink.mute) { if (updating) nav.naming = Naming(l.id, site = true) else naming = !naming }
        }
        val steps = SiteStep.entries.map { it to (l.steps[it] ?: StepSaid(StepState.Waiting)) }
        if (map == null) {
            val done = steps.count { (_, s) -> s.state == StepState.Done || s.state == StepState.None }
            Box(Modifier.padding(top = 16.dp).fillMaxWidth().height(4.dp).background(Ink.raised, RoundedCornerShape(2.dp))) {
                Box(Modifier.fillMaxWidth((done + .5f) / steps.size).fillMaxHeight().background(Ink.pandan, RoundedCornerShape(2.dp)))
            }
        }
        Column(Modifier.padding(top = 16.dp).fillMaxWidth().background(Ink.raised, RoundedCornerShape(18.dp))) {
            steps.forEachIndexed { i, (step, said) ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.line))
                Row(Modifier.padding(horizontal = 16.dp, vertical = 11.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    StepMark(said.state, walled = (map?.walled == true || map?.signIn != null) && step == SiteStep.Opens)
                    Column(Modifier.weight(1f)) {
                        // A site of comics: its chapters and their pages, not episodes and a video.
                        val comics = if (map != null) map.kind == MangaParts.KIND else l.comics
                        Txt(if (comics && step == SiteStep.Episodes) tr("Chapters") else if (comics && step == SiteStep.Video) tr("Pages") else if (l.box && step == SiteStep.Opens) tr("TVBox link") else step.label, type.label.copy(color = if (said.state == StepState.Waiting) Ink.mute else Ink.ivory))
                        said.note?.let { Txt(it, type.small, Modifier.padding(top = 1.dp), 2) }
                    }
                }
            }
        }
        if (map == null) Row(Modifier.padding(top = 14.dp)) { Button(tr("Stop"), look = Look.Quiet, modifier = Modifier.focusRequester(main)) { store.websites.stopLooking() } }
        else {
            // What it is, said big: a source, a members' site to sign in to first, or a website (a wall says why).
            val door = map.signIn != null && !map.works
            val signs = door && store.platform.visits
            Txt(if (map.works) tr("Works as a source") else if (door) tr("Sign in first") else tr("Opens as a website"), type.title, Modifier.padding(top = 20.dp), 2)
            Txt(if (map.works) (if (map.kind == MangaParts.KIND) tr("Its titles show on Home and in Search, and open in Streamlah's reader.") else tr("Its titles show on Home and in Search, and play in Streamlah's player."))
                else if (door) (if (signs) tr("Its titles are only for its members. Sign in to it in Streamlah's browser, press Done, and it is looked at again as you. Your sign-in syncs to your devices.") else tr("This device has no browser to sign in with"))
                else if (map.walled) SiteWalls.says else tr("Its titles couldn't be read: it opens as a website, its videos played in Streamlah's player."),
                type.body, Modifier.padding(top = 4.dp), 5)
            // What it has, as the site says of itself: the person may say otherwise.
            // Along where its six don't fit (Tamil on a phone).
            // A TVBox link has all of them: nothing to choose, and nothing to lose by it.
            if (map.works && !map.tvBox) Box(Modifier.padding(top = 14.dp).horizontalScroll(rememberScrollState())) {
                // A series site (kind "AsianDrama" from before is one too): Western shows, dramas, cartoons alike. Shorts: short dramas, in Shorts.
                // Manga: comics, read (manga, manhwa, webtoons), in Manga.
                val kinds = listOf(null, "Anime", "TvSeries", "Movie", SHORTS_KIND, MangaParts.KIND)
                SlidingChoice(listOf(tr("All"), tr("Anime"), tr("Series"), tr("Films"), Media.Shorts.label, Media.Manga.label), kinds.indexOf(if (map.kind == "AsianDrama") "TvSeries" else map.kind).coerceAtLeast(0)) { i -> l.map = map.copy(kind = kinds[i]) }
            }
            FlowRow(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (map.works) {
                    Button(if (updating) tr("Update") else tr("Add as a source"), if (updating) Icons.check else Icons.plus, Look.Primary, Modifier.focusRequester(main)) { scope.launch { store.websites.keep(true) } }
                    // A TVBox link has no page to open.
                    if (!map.tvBox) Button(tr("Open as a website"), Icons.globe) { val a = l.address; scope.launch { store.websites.keep(false); nav.push(Screen.Site(a)) } }
                } else if (signs) {
                    Button(tr("Sign in"), Icons.key, Look.Primary, Modifier.focusRequester(main)) { store.websites.signIn(l) }
                    Button(tr("Open as a website"), Icons.globe) { val a = l.address; scope.launch { store.websites.keep(false); nav.push(Screen.Site(a)) } }
                } else Button(tr("Open as a website"), Icons.globe, Look.Primary, Modifier.focusRequester(main)) { val a = l.address; scope.launch { store.websites.keep(false); nav.push(Screen.Site(a)) } }
                // Something not found: its report, to StreamLah's Discord or a file, right where it failed.
                if (steps.any { it.second.state == StepState.None }) {
                    Button(tr("Send report"), look = Look.Quiet) { askToSend(nav) { store.websites.send(l) } }
                    Button(tr("Save diagnostic report"), look = Look.Quiet) { store.websites.report(l) }
                }
                Button(tr("Cancel"), look = Look.Quiet) { store.websites.stopLooking() }
            }
        }
    }
}

/** How a step stands, in a small round mark: found, not found (a wall in red), being looked at, still to come. */
@Composable
private fun StepMark(state: StepState, walled: Boolean) {
    val type = LocalType.current
    val ring = Modifier.size(26.dp)
    when (state) {
        StepState.Running -> Box(ring, Alignment.Center) { Busy(width = 26.dp, blob = 12.dp) }
        StepState.Done -> Box(ring.background(good.copy(alpha = .16f), CircleShape), Alignment.Center) { Icon(Icons.check, 15.dp, good) }
        StepState.None -> if (walled) Box(ring.background(Ink.chili.copy(alpha = .16f), CircleShape), Alignment.Center) { Txt("!", type.label.copy(color = Ink.chili, fontWeight = FontWeight.Bold)) }
            else Box(ring.background(Ink.mute.copy(alpha = .14f), CircleShape), Alignment.Center) { Txt("–", type.label.copy(color = Ink.mute, fontWeight = FontWeight.Bold)) }
        StepState.Waiting -> Box(ring.border(2.dp, Ink.line, CircleShape))
    }
}

/** Asked before a website's report goes to StreamLah's Discord: what it says, and that nothing of the person goes. */
private fun askToSend(nav: Nav, send: () -> Unit) {
    nav.sheet = Sheet(tr("Send this site's report to Streamlah's Discord?"), tr("It has the site's address and what Streamlah found on it: nothing of you or this device."), listOf(tr("Cancel") to {}, tr("Send") to send))
}

/** An extension, add-on or website turned off, kept, or on again. */
private fun turnDoing(off: Boolean, run: () -> Unit) = Doing(if (off) tr("Turn on") else tr("Turn off"), Icons.power, note = if (off) null else tr("Kept, but not used until you turn it on"), run = run)
