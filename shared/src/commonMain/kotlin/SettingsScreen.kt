package com.streamlah

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

enum class Part(val word: String) { Player("Player"), Sync("Sync"), Trackers("Trackers"), Watching("Watching and history"), Downloads("Downloads"), Services("Services and keys"), Appearance("Appearance"), Network("Network"), Advanced("Advanced"), Logs("Logs"), Licences("Licences"); val label get() = tr(word) }

private val licences = listOf(
    "TMDB" to "This product uses the TMDB API but is not endorsed or certified by TMDB", "AniList" to "Anime titles and pictures",
    "SkyStream's CloudStream engine, by Akash" to "GPL-3.0", "CloudStream" to "GPL-3.0", "NextLib" to "GPL-3.0", "FFmpeg" to "LGPL-2.1", "TorrServer" to "GPL-3.0", "anacrolix/torrent" to "MPL-2.0", "mpv" to "LGPL", "OpenJDK" to "GPL-2.0 WITH Classpath-exception-2.0", "openjdk-mobile ios-tools" to "AGPL-3.0", "libffi" to "MIT", "NewPipeExtractor" to "GPL-3.0", "Media3" to "Apache-2.0", "Compose and Compose Multiplatform" to "Apache-2.0",
    "Kotlin, coroutines, serialization" to "Apache-2.0", "OkHttp and Okio" to "Apache-2.0", "Coil" to "Apache-2.0", "NiceHttp" to "Apache-2.0", "Jackson" to "Apache-2.0", "Gson" to "Apache-2.0", "jsoup" to "MIT", "AndroidX" to "Apache-2.0",
    "Bricolage Grotesque" to "OFL-1.1", "Figtree" to "OFL-1.1",
)

/** The first page: where everything is, with what it is set to now. */
@Composable
fun SettingsScreen(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val p = store.prefs
    val edge = if (wide) 28.dp else 20.dp
    var bytes by remember { mutableLongStateOf(-1L) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { bytes = store.platform.pictureBytes() }
    // Back from a page: on the line that led there, which is the way in to this screen from then on.
    if (store.platform.keys) LaunchedEffect(nav.closedSheet) { nav.entry.take() }
    fun LazyListScope.part(name: String) = item { Txt(name, type.row, Modifier.padding(top = 22.dp, bottom = 4.dp)) }
    fun LazyListScope.go(name: String, value: String?, note: String, entry: Boolean = false, to: () -> Screen) = item {
        Pick(name, false, value = value, note = note, modifier = if (nav.setting?.let { it == name } ?: entry) Modifier.focusRequester(nav.entry) else Modifier) { nav.setting = name; nav.push(to()) }
    }
    val open = { name: String, url: String -> nav.setting = name; nav.open(store, name, url) }
    fun LazyListScope.page(name: String, note: String, url: String) = item { Pick(name, false, note = note, icon = Icons.forward, modifier = if (nav.setting == name) Modifier.focusRequester(nav.entry) else Modifier) { open(name, url) } }
    // Room above what is in focus, so the first line brings the header with it.
    Margins(150.dp, 70.dp) { LazyColumn(Modifier.widthIn(max = 780.dp).fillMaxSize().focusGroup(), nav.settings, contentPadding = PaddingValues(edge, 28.dp + barHeight(), edge, 120.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Txt(tr("Settings"), type.hero) }
        part(tr("Profile"))
        item {
            Row((if (nav.setting.let { it == null || it == "Profile" }) Modifier.focusRequester(nav.entry) else Modifier).fillMaxWidth().pressable(14.dp) { nav.setting = tr("Profile"); nav.push(Screen.Profiles) }.background(Ink.raised, RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Box(Modifier.avatarSpot(nav.flight, true)) { Avatar(store.profile.avatar, 44.dp) }
                Column(Modifier.weight(1f)) { Txt(store.profile.label, type.row); Txt(tr("Switch, add or edit profiles"), type.small, Modifier.padding(top = 2.dp)) }
                Icon(Icons.forward, 18.dp, Ink.mute)
            }
        }
        if (store.profiles.size > 1) item { val on = store.saved.askProfile; Pick(tr("Ask who's watching at the start"), on, value = if (on) tr("On") else tr("Off"), note = if (on) tr("Pick a profile each time the app starts") else tr("The app opens on the last profile used here")) { store.askAtStart(!on) } }
        go(tr("Sync"), if (store.sync.error != null) tr("Not now") else if (store.sync.on) tr("On") else tr("Off"), tr("Keep watching, My list and profiles on all your devices")) { Screen.Setting(Part.Sync) }
        item { Pick(tr("Watch party"), store.party.active, value = store.party.code?.let { prettyParty(it) } ?: tr("Off"), note = tr("Watch in step with others, each on their own device"), modifier = if (nav.setting == "Watch party") Modifier.focusRequester(nav.entry) else Modifier) { nav.setting = tr("Watch party"); nav.partyPlay = null; nav.party = PartyView.Room } }
        part(tr("Extensions"))
        val isManga = { i: Installed -> i.info.tvTypes == listOf(MangaParts.KIND) }
        val isSky = { i: Installed -> i.sources.any { it.sky } }
        val mine = store.saved.installed.count { !isManga(it) && !isSky(it) }; val newer = store.updates
        go("CloudStream", if (newer > 0) tr("{1} to update", newer) else if (mine > 0) tr("{1} added", mine) else null, tr("Lists of extensions, by address or short code")) { Screen.Extensions(Kind.CloudStream) }
        go(tr("Stremio add-ons"), store.saved.addons.size.let { if (it > 0) tr("{1} added", it) else null }, tr("Catalogs, streams and subtitles")) { Screen.Extensions(Kind.Stremio) }
        if (store.platform.reads) store.saved.installed.count(isManga).let { n -> go(tr("Manga"), if (n > 0) tr("{1} added", n) else null, tr("Mihon and Tachiyomi extensions, by the address of their list")) { Screen.Extensions(Kind.Manga) } }
        store.saved.installed.count(isSky).let { n -> go("SkyStream", if (n > 0) tr("{1} added", n) else null, tr("SkyStream's plugins, by the address or short code of their list")) { Screen.Extensions(Kind.SkyStream) } }
        go("Nuvio", store.saved.nuvio.sumOf { l -> l.scrapers.count { l.on(it) } }.let { if (it > 0) tr("{1} on", it) else null }, tr("Scripts that find streams for films and series")) { Screen.Extensions(Kind.Nuvio) }
        part(tr("Watching"))
        go(tr("Player"), null, tr("Playing, quality, sound, subtitles and skipping")) { Screen.Setting(Part.Player) }
        go(tr("Downloads"), if (store.downloads.open > 0) tr("{1} on the way", store.downloads.open) else null, tr("Where they are kept, how large, and over what")) { Screen.Setting(Part.Downloads) }
        go(tr("Services and keys"), null, tr("Subtitles, TMDB for Explore, and torrents")) { Screen.Setting(Part.Services) }
        go(tr("Trackers"), store.trackers.logins.keys.joinToString(", ") { it.label }.ifEmpty { tr("Off") }, tr("Trakt, Simkl, AniList and MyAnimeList")) { Screen.Setting(Part.Trackers) }
        go(tr("Watching and history"), if (p.history) tr("On") else tr("Off"), tr("What is kept, and the look for new episodes")) { Screen.Setting(Part.Watching) }
        part(tr("App"))
        go(tr("Appearance"), "${p.room.label}, ${p.accent.label}", tr("Colours, the home screen, and how much moves")) { Screen.Setting(Part.Appearance) }
        go(tr("Network"), if (p.dns == Resolver.Off) null else p.dns.label, tr("Secure DNS and the GitHub mirror")) { Screen.Setting(Part.Network) }
        item { Pick(tr("Kept pictures"), false, value = if (bytes < 0) null else "${bytes / 1_048_576} MB", note = tr("They load again when they are needed"), icon = Icons.bin) { scope.launch { store.platform.clearPictures(); bytes = store.platform.pictureBytes(); store.notice = tr("Pictures cleared") } } }
        go(tr("Advanced"), null, tr("Logs and reset")) { Screen.Setting(Part.Advanced) }
        part(tr("About"))
        item { Logo(40.dp, Modifier.padding(top = 2.dp, bottom = 8.dp)) }
        item {
            val u = store.selfUpdate; val r = u.found
            Pick(tr("Version"), false, value = APP_VERSION, note = if (u.part >= 0f) tr("Downloading the update") + "  ${(u.part * 100).toInt()}%" else if (u.checking) tr("Checking for updates") else u.said ?: tr("Check for updates")) {
                if (r != null && u.part < 0f) nav.sheet = updateSheet(store, r) else if (!u.checking && u.part < 0f) scope.launch { u.check()?.let { nav.sheet = updateSheet(store, it) } }
            }
        }
        item { Pick(tr("Developer"), false, note = "Latrixz", icon = Icons.forward, modifier = if (nav.setting == "Developer") Modifier.focusRequester(nav.entry) else Modifier) { nav.setting = tr("Developer"); nav.developer = true } }
        page("Telegram", tr("Join our channel, t.me/streamlah"), "https://t.me/streamlah")
        page("Discord", tr("Talk with us"), "https://discord.gg/8nm4Y8nuhu")
        go(tr("Licences"), null, tr("Free software under the GPL-3.0. It comes without any sources of its own")) { Screen.Setting(Part.Licences) }
    } }
}

/** What the player offers while a video plays is set here for every video, and the rest of the app beside it. */
@Composable
fun SettingPage(page: Part, nav: Nav) {
    if (page == Part.Player) return PlayerSettings(nav)
    if (page == Part.Sync) return SyncPage(nav)
    if (page == Part.Trackers) return TrackersPage(nav)
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val p = store.prefs
    val edge = if (wide) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    var place by remember { mutableStateOf<SubtitlePlace?>(null) }
    var opened by remember { mutableStateOf<String?>(null) }
    val back = remember { FocusRequester() }
    if (store.platform.keys) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; if (!back.take()) first.take() } } }
    fun mark(name: String) = if (opened == name) Modifier.focusRequester(back) else Modifier
    fun <T> LazyListScope.choice(name: String, all: List<T>, now: T, label: (T) -> String, modifier: Modifier = Modifier, about: String? = null, key: String = name, f: (T) -> Unit) =
        item { Pick(name, false, value = label(now), modifier = modifier.then(mark(key))) { opened = key; nav.sheet = Sheet(name, about, all.map { x -> label(x) to { f(x) } }, all.indexOf(now).coerceAtLeast(0)) } }
    fun save(url: TextFieldState) {
        val u = url.text.toString().trim()
        if (!u.startsWith("https://")) store.notice = tr("That isn't an https address") else { store.setPrefs { it.copy(dnsUrl = u) }; store.notice = tr("Saved") }
    }
    var looks by remember { mutableIntStateOf(0) }
    var lines by remember { mutableStateOf<List<String>?>(null) }
    if (page == Part.Logs) LaunchedEffect(looks) { lines = store.platform.logs() }
    fun LazyListScope.switch(name: String, on: Boolean, note: String? = null, modifier: Modifier = Modifier, set: (Prefs) -> Prefs) =
        item { Pick(name, on, value = if (on) tr("On") else tr("Off"), note = note, modifier = modifier) { store.setPrefs(set) } }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 70.dp) { LazyColumn(Modifier.widthIn(max = 780.dp).fillMaxSize().focusGroup(), contentPadding = PaddingValues(edge, 28.dp + barHeight(), edge, 120.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { PageName(page.label, nav) }
        when (page) {
            Part.Player, Part.Sync, Part.Trackers -> {}
            Part.Watching -> {
                    switch(tr("Keep what I watch"), p.history, tr("Keep watching, and the marks on episodes"), Modifier.focusRequester(first)) { it.copy(history = !it.history) }
                    switch(tr("Look for new episodes"), p.checkNew, tr("Of shows you are caught up with, at most every six hours")) { it.copy(checkNew = !it.checkNew) }
                    switch(tr("Suggest titles while I type"), p.hints, tr("Asks IMDb with what is in the search box")) { it.copy(hints = !it.hints) }
                    if (store.platform.tellsDiscord) switch(tr("Show on Discord"), p.discord, tr("Your friends there see what you watch and read, while Discord is open on this computer")) { it.copy(discord = !it.discord) }
                    if (store.saved.searches.isNotEmpty()) item { Pick(tr("Clear my searches"), false, value = "${store.saved.searches.size}") { store.clearSearches(); store.notice = tr("Cleared") } }
                    item { Pick(tr("Import from CloudStream"), false, note = tr("Keep watching and bookmarks from a CloudStream backup. Make one in CloudStream: Settings, Updates and Backup, Back up data")) {
                        val picking = store.platform.pickText { text ->
                            store.notice = tr("Importing…")
                            scope.launch {
                                val plan = store.planCloudStream(text)
                                if (plan == null) { store.notice = null; nav.sheet = Sheet(tr("Import from CloudStream"), tr("That isn't a CloudStream backup"), listOf(tr("Done") to {})); return@launch }
                                fun finish(install: Boolean) = scope.launch {
                                    if (install) store.installAll(plan.install)
                                    store.notice = tr("Importing…")
                                    val said = store.importCloudStream(plan)
                                    store.notice = null
                                    nav.sheet = Sheet(tr("Import from CloudStream"), said, listOf(tr("Done") to {}))
                                }
                                if (plan.install.isEmpty()) finish(false)
                                else {
                                    store.notice = null
                                    // One question: the extensions its titles come from, from the lists it uses.
                                    nav.sheet = Sheet(tr("Install the sources it needs?"),
                                        tr("Your CloudStream backup uses sources that aren't installed here yet: {1}", plan.install.joinToString(", ") { it.second.name }),
                                        listOf(tr("Install and import") to { finish(true) }, tr("Import without them") to { finish(false) }))
                                }
                            }
                        }
                        if (!picking) store.notice = tr("This device has nothing to choose a file with")
                    } }
                    item { Pick(tr("Clear what I watched"), false) {
                        nav.sheet = Sheet(tr("Clear what you watched?"), tr("Keep watching and every episode's mark go. My list stays."), listOf(tr("Keep it") to {}, tr("Clear it") to { store.clearHistory(); store.notice = tr("Cleared") }))
                    } }
            }
            Part.Appearance -> {
                    choice(tr("Theme"), Room.entries, p.room, { it.label }, Modifier.focusRequester(first)) { x -> store.setPrefs { it.copy(room = x, accent = if (x == Room.Pink && it.accent == Accent.Lime) Accent.Pink else it.accent) } }
                    choice(tr("Colour"), Accent.entries, p.accent, { it.label }) { x -> store.setPrefs { it.copy(accent = x) } }
                    choice(tr("Language"), listOf(null) + appLanguages.keys, p.language, key = "language", label = { c -> c?.let { appLanguages[it] } ?: tr("As this device") }) { x -> store.setPrefs { it.copy(language = x) } }
                    switch(tr("Categories in this language"), p.sayLabels, tr("The rows, categories and filters of sources. Off is as they write them")) { it.copy(sayLabels = !it.sayLabels) }
                    choice(tr("Start on"), Tab.entries.filter { it != Tab.Settings }, p.start, { it.label }) { x -> store.setPrefs { it.copy(start = x) } }
                    if (!wide && !store.platform.isTv && !store.platform.hasWindow) choice(tr("Navigation bar"), Dock.entries, p.dock, { it.label }, about = tr("Adaptive gets small while you scroll down and grows back when you scroll up.")) { x -> store.setPrefs { it.copy(dock = x) } }
                    choice(tr("Titles"), Names.entries, p.names, { it.label }) { x -> store.setPrefs { it.copy(names = x) } }
                    switch(tr("Tags on posters"), p.tags, tr("HD, 4K, CAM, DUB and SUB, where the source tells")) { it.copy(tags = !it.tags) }
                    choice(tr("Graphics"), Graphics.entries, p.graphics, { it.label }, about = tr("Lighter leaves out fades and moving backgrounds, for slow boxes.")) { x -> store.setPrefs { it.copy(graphics = x) } }
                    if (!store.platform.hasWindow) switch(tr("Hide the status bar"), p.noBar, tr("The time, battery and signal at the top")) { it.copy(noBar = !it.noBar) }
                    if (store.platform.hasWindow) switch(tr("Full screen"), p.fullScreen) { it.copy(fullScreen = !it.fullScreen) }
                    switch(tr("Banner"), p.banner, tr("The large pictures at the top of the home screen")) { it.copy(banner = !it.banner) }
            }
            Part.Downloads -> {
                    switch(tr("Only over Wi-Fi"), p.downloadWifi, tr("Not over mobile data, or a connection that counts it"), Modifier.focusRequester(first)) { it.copy(downloadWifi = !it.downloadWifi) }
                    choice(tr("Size"), listOf(0, 1080, 720, 480), p.downloadSize, ::sizeName, about = tr("What is chosen to begin with. It is asked each time.")) { x -> store.setPrefs { it.copy(downloadSize = x) } }
                    choice(tr("At once"), listOf(1, 2, 3, 4), p.downloadsAtOnce, { "$it" }) { x -> store.setPrefs { it.copy(downloadsAtOnce = x) }; store.downloads.pump() }
                    switch(tr("Remove what is watched"), p.downloadsGo, tr("As the next episode begins, or at its end")) { it.copy(downloadsGo = !it.downloadsGo) }
                    val places = store.platform.places()
                    if (places.size > 1) choice(tr("Keep them on"), places, places.firstOrNull { it.path == p.downloadPlace } ?: places[0], { it.label + "  ·  " + sizeText(store.platform.freeBytes(it.path)) }, about = tr("For those begun from now on.")) { x -> store.platform.mayKeep(x); store.setPrefs { it.copy(downloadPlace = x.path) } }
                    item { Pick(tr("See what is downloaded"), false, icon = Icons.forward) { nav.stack.clear(); nav.showDownloads() } }
            }
            Part.Services -> {
                    item { Txt(tr("Subtitles"), type.row, Modifier.padding(top = 8.dp, bottom = 2.dp)) }
                    item { Pick(tr("Find online"), false, value = tr("Always on"), note = tr("By title, season and episode. Needs no key"), modifier = Modifier.focusRequester(first)) {} }
                    item { Txt(tr("More places to look, with a key of your own. Keys stay on your devices."), type.small, Modifier.padding(top = 16.dp, bottom = 4.dp), 2) }
                    for (x in SubtitlePlace.entries) if (x != SubtitlePlace.Tmdb && x.debrid == null) item { val on = x.key(store.saved.keys).isNotEmpty(); Pick(x.label, on, value = if (on) tr("On") else tr("Off"), note = x.note, icon = Icons.forward, modifier = mark(x.label)) { opened = x.label; place = x } }
                    item { Txt(tr("Films and shows"), type.row, Modifier.padding(top = 18.dp, bottom = 2.dp)) }
                    item { val x = SubtitlePlace.Tmdb; val own = store.saved.keys.tmdb.isNotEmpty(); Pick(x.label, own, value = if (own) tr("Your key") else if (TrackerIds.tmdb.isNotEmpty()) tr("Built in") else tr("Needs a key"), note = tr("For Explore. A key of your own takes the place of the one built in"), icon = Icons.forward, modifier = mark(x.label)) { opened = x.label; place = x } }
                    item { Txt(tr("Torrents"), type.row, Modifier.padding(top = 18.dp, bottom = 2.dp)) }
                    if (store.platform.torrents) item { Pick(tr("Play with peers"), p.torrents, value = if (p.torrents) tr("On") else tr("Off"), note = tr("Through a torrent server on this device"), modifier = mark("peers")) {
                        opened = "peers"
                        if (p.torrents) store.setPrefs { it.copy(torrents = false) }
                        else nav.sheet = Sheet(tr("Play torrents with peers?"), tr("While a torrent plays, this device downloads it from other people and shares the parts it has with them, and they see its address. Where that is against the law or your network's rules, leave it off."), listOf(tr("Leave it off") to {}, tr("Turn on") to { store.setPrefs { it.copy(torrents = true) } }))
                    } }
                    else item { Txt(tr("This device plays torrents only through a debrid service"), type.small, Modifier.padding(top = 4.dp), 3) }
                    item { Txt(tr("A debrid service, with a key of your own, plays the torrents it holds at once, without peers."), type.small, Modifier.padding(top = 16.dp, bottom = 4.dp), 3) }
                    for (x in SubtitlePlace.entries) if (x.debrid != null) item { val on = x.key(store.saved.keys).isNotEmpty(); Pick(x.label, on, value = if (on) tr("On") else tr("Off"), note = x.note, icon = Icons.forward, modifier = mark(x.label)) { opened = x.label; place = x } }
            }
            Part.Network -> {
                    if (store.platform.hasDns) {
                        choice(tr("Secure DNS"), Resolver.entries, p.dns, { it.label }, Modifier.focusRequester(first), tr("Looks addresses up over https, where a network blocks sites by name. Whoever you choose sees the names of the sites you reach.")) { x -> store.setPrefs { it.copy(dns = x) } }
                        if (p.dns == Resolver.Custom) item {
                            val url = remember { TextFieldState(p.dnsUrl) }
                            Row(Modifier.padding(6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                Field(url, "https://…/dns-query", Modifier.weight(1f), ImeAction.Done) { save(url) }
                                Button(tr("Use"), null, Look.Primary) { save(url) }
                            }
                        }
                    }
                    item { Pick(tr("GitHub mirror"), p.mirror, value = if (p.mirror) tr("On") else tr("Off"), note = tr("Lists and extensions by way of jsDelivr, where GitHub is blocked. They can be half a day behind"), modifier = if (store.platform.hasDns) Modifier else Modifier.focusRequester(first)) { store.setPrefs { it.copy(mirror = !it.mirror) } } }
            }
            Part.Advanced -> {
                    item { Pick(tr("Logs"), false, note = tr("What the app has said lately, for finding faults"), modifier = Modifier.focusRequester(first)) { nav.push(Screen.Setting(Part.Logs)) } }
                    item { Pick(tr("Reset, and keep extensions"), false, note = tr("History, My list and settings go"), modifier = mark("reset")) {
                        opened = "reset"; nav.sheet = Sheet(tr("Reset?"), tr("History, My list and every setting go. Extensions and add-ons stay."), listOf(tr("Keep it") to {}, tr("Reset") to { store.reset(true); Unit }))
                    } }
                    item { Pick(tr("Reset everything"), false, note = tr("As on the first day"), modifier = mark("all")) {
                        opened = "all"; nav.sheet = Sheet(tr("Reset everything?"), tr("Extensions and add-ons go too."), listOf(tr("Keep it") to {}, tr("Reset everything") to { store.reset(false); Unit }))
                    } }
            }
            Part.Logs -> {
                    item { Pick(tr("Look again"), false, modifier = Modifier.focusRequester(first)) { looks++ } }
                    if (lines != null && lines!!.isEmpty()) item { Txt(tr("Nothing yet."), type.body) }
                    // The newest first; each can be focused, so a remote can move through them.
                    items(lines.orEmpty().size) { i -> val l = lines!![lines!!.lastIndex - i]; Box(Modifier.fillMaxWidth().pressable(8.dp) {}.padding(vertical = 2.dp)) { Txt(l, type.small, maxLines = 4) } }
            }
            Part.Licences -> {
                    items(licences.size) { i -> val (name, l) = licences[i]; Pick(name, false, value = l, modifier = if (i == 0) Modifier.focusRequester(first) else Modifier) {} }
            }
        }
    } }
        place?.let { ServicePanel(it) { place = null; nav.closedSheet++ } }
    }
}

enum class SubtitlePlace(val label: String, val id: String, val more: String, val page: String) {
    OpenSubtitles("OpenSubtitles", "os", "The largest. A name and password raise how many a day", "https://www.opensubtitles.com/en/consumers"),
    SubDL("SubDL", "subdl", "Films and series", "https://subdl.com/panel/api"),
    SubSource("SubSource", "subsource", "Films and series", "https://subsource.net/api-docs"),
    Tmdb("TMDB", "tmdb", "Films and shows in Explore, and some Nuvio scrapers. An API key is free", "https://www.themoviedb.org/settings/api"),
    RealDebrid("Real-Debrid", "rd", "Torrents it holds play at once, as plain links", "https://real-debrid.com/apitoken"),
    AllDebrid("AllDebrid", "ad", "Torrents it holds play at once, as plain links", "https://alldebrid.com/apikeys"),
    TorBox("TorBox", "torbox", "Torrents it holds play at once, as plain links", "https://torbox.app/settings");
    val note get() = tr(more)
    val debrid get() = Debrid.entries.firstOrNull { it.id == id }
    fun key(k: Keys) = when (this) { OpenSubtitles -> k.osKey; SubDL -> k.subdl; SubSource -> k.subsource; Tmdb -> k.tmdb; RealDebrid -> k.rd; AllDebrid -> k.ad; TorBox -> k.torbox }
}

/** One service: its key, whether it works, and where a key comes from. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BoxScope.ServicePanel(x: SubtitlePlace, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val k = store.saved.keys
    val fields = remember { if (x == SubtitlePlace.OpenSubtitles) listOf(TextFieldState(k.osKey), TextFieldState(k.osName), TextFieldState(k.osPassword)) else listOf(TextFieldState(x.key(k))) }
    val hints = listOf(tr("Key"), tr("Name (not needed)"), tr("Password (not needed)"))
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    if (!store.platform.hasTouch) LaunchedEffect(Unit) { first.take() }
    store.platform.BackHandler(true, onClose)
    fun put(v: List<String>) = store.setKeys { when (x) { SubtitlePlace.OpenSubtitles -> it.copy(osKey = v[0], osName = v[1], osPassword = v[2]); SubtitlePlace.SubDL -> it.copy(subdl = v[0]); SubtitlePlace.SubSource -> it.copy(subsource = v[0]); SubtitlePlace.Tmdb -> it.copy(tmdb = v[0]); SubtitlePlace.RealDebrid -> it.copy(rd = v[0]); SubtitlePlace.AllDebrid -> it.copy(ad = v[0]); SubtitlePlace.TorBox -> it.copy(torbox = v[0]) } }
    fun save() {
        val v = fields.map { it.text.toString().trim() }
        if (v[0].isEmpty()) { said = false to tr("It needs a key"); return }
        put(v)
        if (!busy) scope.launch { busy = true; said = null; try { val wrong = x.debrid.let { d -> if (d != null) store.torrents.check(d, v[0]) else store.services.check(x.id) }; said = if (wrong == null) true to tr("{1} works", x.label) else false to wrong } finally { busy = false } }
    }
    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xB3000000)).clickable(null, null) { onClose() }.focusProperties { canFocus = false })
    Row(Modifier.align(Alignment.Center).imePadding().padding(16.dp).widthIn(max = 680.dp).background(Ink.panel, RoundedCornerShape(26.dp)).clickable(null, null) {}.focusProperties { canFocus = false }.padding(26.dp), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f).then(if (store.platform.hasTouch) Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()) else Modifier).focusProperties { canFocus = true }.keepsFocus(), Arrangement.spacedBy(10.dp)) {
            Txt(x.label, type.title)
            Txt(x.note, type.small, Modifier.padding(bottom = 8.dp), 2)
            fields.forEachIndexed { i, t -> Field(t, hints[i], (if (i == 0) Modifier.focusRequester(first) else Modifier).fillMaxWidth(), ImeAction.Done, hidden = i == 2, ground = Ink.base) { save() } }
            Txt(if (busy) tr("Checking") else said?.second ?: " ", type.small.copy(color = if (said?.first == false && !busy) Ink.chili else Ink.pandan), maxLines = 2)
            if (!wide) Button(tr("Get a key")) { store.platform.openPage(x.page) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(tr("Save and check"), look = Look.Primary) { save() }
                if (x.key(k).isNotEmpty()) Button(tr("Take it out"), look = Look.Quiet) { put(listOf("", "", "")); fields.forEach { f -> f.edit { replace(0, length, "") } }; said = null; first.requestFocus() }
                Button(tr("Close"), look = Look.Quiet, onClick = onClose)
            }
        }
        if (wide) Column(Modifier.width(176.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            QrPicture(x.page, 164.dp)
            Txt(tr("Get a key with your phone"), type.label.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), maxLines = 2)
            Txt(x.page.removePrefix("https://").removePrefix("www."), type.small.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), maxLines = 2)
        }
    }
}
