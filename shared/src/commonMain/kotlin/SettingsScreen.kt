package com.streamlah

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*

/** Pages Streamlah TV ([Lite]) has no use for: the readers, and the Browser, which has no tab there. Kept, synced, only not shown. */
val LITE_HIDDEN = setOf(Part.Manga, Part.Novels, Part.Browser)

enum class Part(val word: String) { Player("Player"), Sync("Sync"), Remote("Phone remote"), Trackers("Trackers"), Watching("Watching and history"), Music("Music"), Downloads("Downloads"), Services("Services and keys"), Appearance("Appearance"), Network("Network"), Advanced("Advanced"), Logs("Logs"), Licences("Licences"), Servers("Media servers"), Backup("Backup and restore"), Live("Live TV"), Novels("Novel reader"), Manga("Manga reader"), Tabs("Navigation bar"), TitlePage("Title page"), Space("Private space"), HomeRows("Home rows"), Share("Share setup"), Browser("Browser"), Models("Translate on this device"), Ambient("Ambient light"), Glass("Liquid glass"), MpvFiles("Your mpv files"), Features("Features"); val label get() = tr(word) }

/** Appearance's tabs: Theme, Home, Text, This device. */
private const val LOOK_TABS = 4

/** A line of the logs that says something went wrong. */
private val FAULT = Regex("(?i)\\b(error|failed|fail|exception|crash|couldn't|can't)\\b")

/** What Android says on any healthy device in words like a fault's: a method it won't compile ahead, a WebView without its trial settings. */
private val HARMLESS = Regex("failed lock verification and will run slower|variations_seed_loader\\.cc.*Seed missing signature")

/** Whether [entry] of the logs says something went wrong. A crash kept with its last lines is one entry: each line is asked by itself. */
internal fun logFault(entry: String) = entry.lineSequence().any { FAULT.containsMatchIn(it) && !HARMLESS.containsMatchIn(it) }

private val licences = listOf(
    "TMDB" to "This product uses the TMDB API but is not endorsed or certified by TMDB", "AniList" to "Anime titles and pictures", "Trakt" to "Streamlah uses Trakt but is not endorsed or certified by Trakt", "Simkl" to "simkl.com", "MyAnimeList" to "myanimelist.net",
    "SkyStream's CloudStream engine, by Akash" to "GPL-3.0", "CloudStream" to "GPL-3.0", "NextLib" to "GPL-3.0", "FFmpeg" to "LGPL-2.1", "TorrServer" to "GPL-3.0", "anacrolix/torrent" to "MPL-2.0", "mpv" to "LGPL", "OpenJDK" to "GPL-2.0 WITH Classpath-exception-2.0", "openjdk-mobile ios-tools" to "AGPL-3.0", "libffi" to "MIT", "NewPipeExtractor" to "GPL-3.0", "Media3" to "Apache-2.0", "Compose and Compose Multiplatform" to "Apache-2.0",
    "Kotlin, coroutines, serialization" to "Apache-2.0", "OkHttp and Okio" to "Apache-2.0", "Coil" to "Apache-2.0", "NiceHttp" to "Apache-2.0", "Jackson" to "Apache-2.0", "Gson" to "Apache-2.0", "jsoup" to "MIT", "AndroidX" to "Apache-2.0", "smbj" to "Apache-2.0", "Bouncy Castle" to "MIT",
    "cheerio, htmlparser2, dayjs, noble-ciphers" to "MIT", "edge-tts (its Read aloud stamp, ported)" to "LGPL-3.0",
    "Yorin's media prelude" to "Apache-2.0",
    "Bricolage Grotesque" to "OFL-1.1", "Figtree" to "OFL-1.1", "Literata" to "OFL-1.1", "Lora" to "OFL-1.1", "Atkinson Hyperlegible" to "OFL-1.1", "Hugeicons (the free set)" to "MIT",
)

/**
 * The first page: where everything is, with what it is set to now, in groups of lines each with its picture. On a wide screen
 * (a computer, a tablet, a TV) the list stays at the side and the page chosen is beside it ([SettingsPanes]).
 */
@Composable
fun SettingsScreen(nav: Nav, /** Opened over a page, with the way back to it. */ back: Boolean = false) {
    val store = LocalStore.current
    // Under the Wheel: the profiles, and the version (a dot when an update is out: tapped, it; else a look for one).
    val checking = rememberCoroutineScope()
    val u = store.selfUpdate
    WheelSides(nav, Tab.Settings, Side(Icons.people, tr("Profile"), face = true) { nav.setting = tr("Profile"); nav.push(Screen.Profiles) },
        Side(Icons.info, tr("About"), dot = u.found != null) { val r = u.found; if (u.busy) u.open = true else if (r != null) nav.sheet = updateSheet(store, r) else if (!u.checking) checking.launch { u.check()?.let { nav.sheet = updateSheet(store, it) } } }, on = !back)
    // Opened over a page (the profile's gear), its own ground: as a tab the tabs paint it, but over a page nothing else does, and with
    // motion off (no fade between them) the page beneath showed through and what was drawn before stayed smeared on (Discord: Mahdi).
    BoxWithConstraints(if (back) Modifier.fillMaxSize().ground() else Modifier.fillMaxSize()) {
        // A TV with lighter graphics (its own): one page at a time, the list and then the page chosen, full size, as a phone's;
        // the page beside the list redrew both on each press.
        val oneAtATime = store.platform.isTv && store.light
        if (!back && !oneAtATime && (store.platform.isTv || maxWidth >= 900.dp)) SettingsPanes(nav) else SettingsList(nav, back, false)
    }
}

/**
 * The list at the side, and the page beside it. Up and down the list show each page; right or OK goes into it, and back
 * (or left, on a line that isn't a choice) comes out to the list again, on its line. Pages opened from a page open over it, here.
 */
@Composable
private fun SettingsPanes(nav: Nav) {
    val store = LocalStore.current
    DisposableEffect(nav) { nav.paned = true; nav.paneGo.intValue = 0; onDispose { nav.paned = false; nav.inner.clear() } }
    // Private space's page beside the list goes with its line: hidden again by the logo's 7 taps (or the space locked), Sync's shows.
    val spaceGone = store.space == null && !store.prefs.spaceLine
    if (spaceGone && (nav.pane == Part.Space || Part.Space in nav.inner)) SideEffect { nav.inner.clear(); nav.pane = null; nav.paneGo.intValue = 0 }
    val part = (nav.inner.lastOrNull() ?: nav.pane ?: Part.Sync).let { if (spaceGone && it == Part.Space) Part.Sync else it }
    var inPage by remember { mutableStateOf(false) }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val out = rememberCoroutineScope()
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    // Its line may be out of sight: scrolled to first, so it is there to take the focus.
    fun toList() { out.launch { nav.setting?.let { nav.rowAt[it] }?.let { i -> if (nav.settings.layoutInfo.visibleItemsInfo.none { it.index == i }) nav.settings.scrollToItem((i - 2).coerceAtLeast(0)) }; nav.entry.take() } }
    // The page of the line the focus rests on: built once it has stayed there a moment, not for each line passed (see [PaneWait]).
    val light = store.light
    val settle = remember(light) { PaneWait(if (light) LIGHT_SETTLE_MS else SETTLE_MS) }
    fun enter() { settle.now(); nav.paneGo.intValue++ }
    // Back: from a page opened from a page, to that page; from a page, to the list.
    store.platform.BackHandler(nav.inner.isNotEmpty() || inPage) { if (nav.inner.isNotEmpty()) { nav.inner.removeAt(nav.inner.lastIndex); enter() } else toList() }
    fun KeyEvent.toward(page: Boolean) = type == KeyEventType.KeyDown && key == (if (page != rtl) Key.DirectionRight else Key.DirectionLeft)
    Row(Modifier.fillMaxSize()) {
        Box(Modifier.width(330.dp).fillMaxHeight().ownLayer().onKeyEvent { e -> if (e.toward(true)) { enter(); true } else false }) { SettingsList(nav, false, true, settle) }
        Box(Modifier.fillMaxHeight().width(1.dp).background(Ink.line))
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().ownLayer().onFocusChanged { inPage = it.hasFocus }.onKeyEvent { e ->
            if (!e.toward(false)) false
            // Toward the list: first to what is beside it in the page (the Player's tabs, a row of buttons); from its edge, to the list, on the page's line.
            else { if (!focus.moveFocus(if (rtl) androidx.compose.ui.focus.FocusDirection.Right else androidx.compose.ui.focus.FocusDirection.Left)) toList(); true }
        }
            // Never straight across to whichever line of the list is beside it: to the page's own line, above.
            .focusProperties { onExit = { if (requestedFocusDirection == (if (rtl) androidx.compose.ui.focus.FocusDirection.Right else androidx.compose.ui.focus.FocusDirection.Left)) cancelFocusChange() } }.focusGroup()) {
            CompositionLocalProvider(LocalPaned provides true, LocalWide provides (maxWidth >= 720.dp), LocalPaneGo provides nav.paneGo, LocalRoom provides maxWidth) {
                val ext = nav.paneScreen?.second
                // A page's state (how far down, the line that opened another) kept while a page opened from it is shown, for Back to
                // come to that line; each page chosen in the list anew.
                val kept = key(nav.pane, ext) { androidx.compose.runtime.saveable.rememberSaveableStateHolder() }
                if (nav.inner.isEmpty() && ext != null) key(ext) { ExtensionsScreen(ext, nav) } else key(part) { kept.SaveableStateProvider(part.name) { SettingPage(part, nav) } }
            }
        }
    }
}

@Composable
private fun SettingsList(nav: Nav, back: Boolean, paned: Boolean, settle: PaneWait? = null) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val p = store.prefs
    val edge = if (wide) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    // Back from a page: on the line that led there, which is the way in to this screen from then on.
    if (store.platform.keys) LaunchedEffect(nav.closedSheet) { nav.entry.take() }
    // Each line asks only whether it is the one: the line in focus changing (each press of the remote) composes the two lines it
    // went between, not every line of the list, which on a TV's slow processor was most of each press's frame.
    @Composable fun mark(name: String, entry: Boolean = false): Modifier {
        val me by remember(name, entry) { derivedStateOf { nav.setting?.let { it == name } ?: entry } }
        return if (me) Modifier.focusRequester(nav.entry) else Modifier
    }
    // Beside the page (two panes): a page of Settings is shown there as its line is come to, and gone into as it is chosen.
    val modes = androidx.compose.ui.platform.LocalInputModeManager.current
    fun Lines.go(icon: ImageVector, hue: Color, name: String, value: String?, note: String, entry: Boolean = false, /** A setting Settings' search found: its page is opened at it ([Nav.found]) once chosen. */ found: String? = null, to: () -> Screen) =
        row(name) { e: End ->
            val target = if (paned) to() else null
            val part = (target as? Screen.Setting)?.page
            // The extensions too (Discover, Installed): beside the list, as a page of Settings is.
            val besides = part != null || target is Screen.Extensions
            fun show() {
                // Another page only: the focus coming back to the line of the page shown (from a page opened from it, Navigation bar) leaves it as it is.
                if (part != null) { if (nav.pane != part || nav.paneScreen != null) { nav.inner.clear(); nav.paneScreen = null; nav.pane = part; nav.paneGo.intValue = 0 } }
                else if (nav.paneScreen?.first != name) { nav.inner.clear(); nav.paneScreen = name to (to() as Screen.Extensions); nav.paneGo.intValue = 0 }
            }
            val chosen by remember(part, name) { derivedStateOf { if (part != null) nav.paneScreen == null && part == (nav.pane ?: Part.Sync) else target is Screen.Extensions && nav.paneScreen?.first == name && nav.inner.isEmpty() } }
            // Its page shown as the line takes the focus (a remote, the arrow keys); a mouse only pointing at it changes nothing: a click does.
            SettingLine(icon, hue, name, e, value, note, modifier = mark(name, entry).then(if (besides) Modifier.onFocusChanged { if (it.isFocused) { nav.setting = name; if (settle != null) settle.later(scope, ::show) else show() } } else Modifier), chosen = chosen, narrow = paned, say = found != null) {
                nav.setting = name
                // Not as it is drawn or come to: to() is asked for the page beside the list then.
                if (found != null) nav.found = found
                // Chosen with OK or Enter, gone into; touched or clicked, shown beside the list, the list keeping the focus.
                if (besides) { settle?.drop(); show(); if (modes.inputMode == androidx.compose.ui.input.InputMode.Keyboard) nav.paneGo.intValue++ else nav.paneGo.intValue = 0 } else nav.push(to())
            }
        }
    val open = { name: String, url: String -> nav.setting = name; nav.open(store, name, url) }
    fun Lines.addLine() = row(tr("Add extensions")) { e: End -> SettingLine(Icons.plus, Hue.teal, tr("Add extensions"), e, note = tr("A link, a short code, or search"), modifier = mark(tr("Add extensions"))) { nav.setting = tr("Add extensions"); nav.adding = Adding() } }
    // Lines of this list that search shows too ([frontSettings]).
    fun Lines.askLine() = row { e: End -> val on = store.saved.askProfile; SettingLine(Icons.people, Hue.violet, tr("Ask who's watching at the start"), e, if (on) tr("On") else tr("Off"), if (on) tr("Pick a profile each time the app starts") else tr("The app opens on the last profile used here"), on = on, arrow = false) { store.askAtStart(!on) } }
    fun Lines.discoverLine() = go(Icons.compass, Hue.green, tr("Discover"), Directory.shown(store.prefs.directory) ?: tr("None"), tr("Extensions from a directory, to install with one press")) { Screen.Extensions() }
    fun Lines.installedLine() {
        val added = store.saved.installed.size + store.saved.addons.size + store.saved.nuvio.size
        go(Icons.puzzle, Hue.blue, tr("Installed"), if (store.updates > 0) tr("{1} to update", store.updates) else if (added > 0) tr("{1} added", added) else null, tr("CloudStream, Stremio, Aniyomi, SkyStream, Nuvio, manga and novels")) { if (paned) Screen.Extensions(Kind.CloudStream) else Screen.Extensions(if (store.updates > 0) null else Kind.CloudStream).also { if (store.updates > 0) it.tab = Pane.Updates } }
    }
    fun Lines.partyLine() = row { e: End -> SettingLine(Icons.chat, Hue.pink, tr("Watch party"), e, store.party.code?.let { prettyParty(it) } ?: tr("Off"), tr("Watch in step with others, each on their own device"), on = store.party.active, modifier = if (nav.setting == "Watch party") Modifier.focusRequester(nav.entry) else Modifier) { nav.setting = tr("Watch party"); nav.partyPlay = null; nav.party = PartyView.Room } }
    fun Lines.versionLine() {
        row { e: End ->
            var taps by remember { mutableIntStateOf(0) }; var tappedAt by remember { mutableLongStateOf(0L) }
            val u = store.selfUpdate; val r = u.found
            SettingLine(Icons.info, Ink.pandan, tr("Version"), e, APP_VERSION, if (u.part >= 0f) tr("Updating · {1}%", (u.part * 100).toInt()) else if (u.busy) tr("Downloading the update") else if (u.checking) tr("Checking for updates") else u.said ?: tr("Check for updates"), on = r != null, arrow = false, below = if (u.busy) u.part else null) {
                // Tapped seven times quickly, where that is how the profile's private space opens.
                val t = store.platform.now(); taps = (if (t - tappedAt < 1500) taps else 0) + 1; tappedAt = t
                if (taps >= 7 && store.spaceWay == SpaceWay.Version && store.space == null) { taps = 0; nav.spaceAsk = false; return@SettingLine }
                if (taps > 1) return@SettingLine
                // A moment later, for everyone: an update's sheet at the first tap came between it and the other six.
                scope.launch {
                    kotlinx.coroutines.delay(400); if (taps != 1) return@launch
                    if (u.busy) u.open = true else if (r != null) nav.sheet = updateSheet(store, r) else if (!u.checking) u.check()?.let { if (taps <= 1) nav.sheet = updateSheet(store, it) }
                }
            }
        }
    }
    fun Lines.developerLine() = row { e: End -> SettingLine(Icons.github, Hue.slate, tr("Developer"), e, note = "Latrixz", modifier = mark("Developer")) { nav.setting = tr("Developer"); nav.developer = true } }
    // On Installed, under the lists; found by search, it is turned on or off there and then.
    fun Lines.updatesLine() = row { e: End -> val on = store.prefs.autoUpdate; SettingLine(Icons.refresh, Hue.blue, tr("Update extensions by themselves"), e, if (on) tr("On") else tr("Off"), tr("Each time the app starts, and when a list is opened"), on = on, arrow = false) { store.setPrefs { it.copy(autoUpdate = !on) } } }
    fun Lines.twiceLine() = row { e: End -> val on = store.prefs.app.twins; SettingLine(Icons.copy, Hue.violet, tr("Find sources added twice"), e, if (on) tr("On") else tr("Off"), tr("Says which came from more than one list and how old each copy is. You choose what to remove"), on = on, arrow = false) { store.findTwice(!on) } }
    fun Lines.front(name: String) { when (name) { "Ask who's watching at the start" -> askLine(); "Add extensions" -> addLine(); "Discover" -> discoverLine(); "Installed" -> installedLine(); "Update extensions by themselves" -> updatesLine(); "Find sources added twice" -> twiceLine(); "Watch party" -> partyLine(); "Version" -> versionLine(); "Developer" -> developerLine() } }
    val wideHere = LocalWide.current
    fun Lines.page(icon: ImageVector, hue: Color, name: String, note: String, url: String) = row { e: End -> SettingLine(icon, hue, name, e, note = note, modifier = mark(name)) { open(name, url) } }
    // Under the logo, no more room than keeps all its 7 taps clear of the notice that counts them (84dp up, one line or two): with no
    // tabs at the foot it lies below the notice; on a phone, over the tabs, just above it. Higher while something else floats there:
    // the small music player, or on a phone what is downloading, which the notice pushes up.
    val low = railed() || back
    val playing = store.music.player.now != null && store.music.player.playing
    val fetching = store.prefs.downloadsBar && store.downloads.all.any { it.state == Saved2.Running || it.state == Saved2.Waiting }
    val foot = (if (low) (if (playing) 140.dp else 28.dp) else if (playing || fetching) 200.dp else 140.dp) + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // Room above what is in focus, so the first line brings the header with it.
    // Its search results are named as the lines they open: not taken for them (foundHere).
    Margins(150.dp, 70.dp) { CompositionLocalProvider(LocalFindsHere provides false) { val middle = centred(780.dp, edge); LazyColumn(if (paned) Modifier.fillMaxSize().focusGroup().scrollBar(nav.settings) else Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(nav.settings), nav.settings, contentPadding = if (paned) PaddingValues(14.dp, 28.dp + barHeight(), 14.dp, foot) else PaddingValues(middle.side, 28.dp + barHeight(), middle.side, foot)) {
        item { if (back) PageName(tr("Settings"), nav, Modifier.padding(start = 4.dp, bottom = 6.dp)) else if (paned) PageHead(tr("Settings"), nav, back = false) else Txt(tr("Settings"), type.hero, Modifier.padding(start = 4.dp, bottom = 6.dp)) }
        // Search: every setting by its name, from settingsIndex, and the pages by theirs.
        item { Field(nav.settingsFind, tr("Search settings"), Modifier.fillMaxWidth().padding(top = 8.dp), icon = Icons.search, onClear = { nav.settingsFind.clearText() }) {} }
        val q = nav.settingsFind.text.toString().trim()
        if (q.isNotEmpty()) {
            val hits = (Part.entries.filter { (it != Part.Space || store.space != null || p.spaceLine) && (it != Part.Models || store.platform.deviceAi != null) && it.on && !(Lite.on && it in LITE_HIDDEN) }.filter { it.label.contains(q, true) || it.word.contains(q, true) }.map { it to null } +
                settingsIndex.filter { (part, w) -> part.on && !(Lite.on && part in LITE_HIDDEN) && (part != Part.Space || store.space != null || p.spaceLine) && ((part != Part.Models && (part != Part.Services || w != "On this device")) || store.platform.deviceAi != null) && (w !in deskOnlySettings || store.platform.hasWindow) && (w !in bioUnlockWords || store.biometric?.strong?.unlockWord == w) && (w !in touchOnlySettings || part != Part.Player || store.platform.hasTouch) && (w !in notTvSettings || !store.platform.isTv) && (w !in tvOnlySettings || store.platform.isTv) && (w !in keysOnlySettings || store.platform.isTv || store.platform.hasWindow) && settingThere(part, w, store, wideHere) && (w !in secondPlayerSettings || store.platform.secondPlayer != null) && (w != REMOVE_MPV || store.platform.secondPlayer?.here == true) && (w !in christmasSettings || snowSeason(store.platform.today())) && (tr(w).contains(q, true) || w.contains(q, true) || settingsAlso[w].orEmpty().any { it.contains(q, true) }) }).distinctBy { (part, w) -> part to (w?.let { tr(it) }) }
                // Those called just that before those with it somewhere in their name.
                .sortedByDescending { (part, w) -> (w?.let { tr(it) } ?: part.label).equals(q, true) }.take(60)
            // The list's own lines: by their names, what they say, or what people call them.
            val fronts = frontSettings.filter { (w, also) -> (w != "Ask who's watching at the start" || store.profiles.size > 1) && (w != "Update extensions by themselves" && w != "Find sources added twice" || store.saved.repos.isNotEmpty()) && (also + w).any { it.contains(q, true) || tr(it).contains(q, true) } }.keys
            if (hits.isEmpty() && fronts.isEmpty()) item { Txt(tr("No setting is called that"), type.small, Modifier.padding(start = 4.dp, top = 20.dp)) }
            else group(tr("Found")) { fronts.forEach { front(it) }; hits.forEach { (part, w) -> go(part.icon, part.hue, w?.let { tr(it) } ?: part.label, null, if (w == null) part.about ?: "" else part.label, found = w?.let { tr(it) }) { Screen.Setting(part) } } }
            return@LazyColumn
        }
        val count = intArrayOf(2)
        group(tr("You"), count, nav.rowAt) {
            row { e: End ->
                Row(Modifier.lineOf(e).then(mark("Profile", true)).fillMaxWidth().pressable(18.dp, inside = e.ring) { nav.setting = tr("Profile"); nav.push(Screen.Profiles) }.background(Ink.raised, e.shape).padding(horizontal = 14.dp, vertical = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    // Opened over the profile, no picture flies here from the corner: it is simply there.
                    Box(Modifier.testTag("settingsFace").then(if (back) Modifier else Modifier.avatarSpot(nav.flight, true))) { Avatar(store.profile, 52.dp) }
                    Column(Modifier.weight(1f)) { Txt(store.profile.label, type.row, maxLines = 1); Txt(tr("Switch, add or edit profiles"), type.small, Modifier.padding(top = 3.dp)) }
                    Icon(Icons.forward, 16.dp, Ink.mute)
                }
            }
            if (store.profiles.size > 1) askLine()
            go(Icons.cloud, Hue.blue, tr("Sync"), if (store.sync.error != null) tr("Not now") else if (store.sync.on) tr("On") else tr("Off"), tr("Keep watching, lists, profiles and extensions on all your devices")) { Screen.Setting(Part.Sync) }
            go(Icons.phone, Hue.teal, tr("Phone remote"), if (store.remoteHost.can && !store.remoteHost.kept.on) tr("Off") else null, Part.Remote.about.orEmpty()) { Screen.Setting(Part.Remote) }
            go(Icons.pulse, Hue.pink, tr("Trackers"), store.trackers.logins.keys.joinToString(", ") { it.label }.ifEmpty { tr("Off") }, tr("Trakt, Simkl, AniList and MyAnimeList")) { Screen.Setting(Part.Trackers) }
            go(Icons.box, Hue.green, tr("Backup and restore"), null, tr("Your lists, profiles and settings in a file, for another device or after installing again")) { Screen.Setting(Part.Backup) }
            // Only from inside it, or where the logo below was tapped 7 times: otherwise, Settings says nothing of it.
            if (store.space != null || p.spaceLine) go(Icons.lock, Hue.violet, tr("Private space"), null, tr("A hidden place for NSFW, with a password")) { Screen.Setting(Part.Space) }
        }
        group(tr("Extensions"), count, nav.rowAt) {
            // The one Add box: a link of any kind, a short code, or a search; it opens over Settings.
            addLine()
            // The directory in use shows here; Discover itself changes it (Change directory) or asks for one while there is none.
            discoverLine()
            // Every kind in one: their chips are on the page itself.
            installedLine()
            go(Part.Share.icon, Part.Share.hue, Part.Share.label, null, Part.Share.about.orEmpty()) { Screen.Setting(Part.Share) }
            go(Icons.server, Hue.slate, tr("Media servers"), store.servers.count { !it.kind.web }.let { if (it > 0) tr("{1} added", it) else null }, tr("Your own collection: Jellyfin, Emby, Plex, or folders on your NAS")) { Screen.Setting(Part.Servers) }
            go(Icons.key, Hue.amber, tr("Services and keys"), null, tr("Subtitles, TMDB, torrents and translation")) { Screen.Setting(Part.Services) }
        }
        group(tr("Watching"), count, nav.rowAt) {
            go(Icons.play, Hue.red, tr("Player"), null, tr("Playing, streams, sound, subtitles and skipping")) { Screen.Setting(Part.Player) }
            if (Feature.Music.on) go(MusicIcons.note, Hue.pink, tr("Music"), store.music.tones.let { it.own?.name ?: it.style.scene.label }, tr("Its player's look, its sound and how songs play")) { Screen.Setting(Part.Music) }
            if (Feature.Live.on) go(Icons.tv, Hue.red, tr("Live TV"), if (!p.liveHome) tr("Off") else store.saved.playlists.size.let { if (it > 0) counted(it, "list") else null }, tr("Playlists (.m3u), the live channels of add-ons, and the row on Home")) { Screen.Setting(Part.Live) }
            go(Icons.download, Hue.green, tr("Downloads"), if (store.downloads.open > 0) tr("{1} on the way", store.downloads.open) else null, tr("Where they are kept, how large, and over what")) { Screen.Setting(Part.Downloads) }
            go(Icons.clock, Hue.blue, tr("Watching and history"), if (p.history) tr("On") else tr("Off"), tr("What is kept, and the look for new episodes")) { Screen.Setting(Part.Watching) }
            partyLine()
        }
        // Streamlah TV reads nothing (manga, novels): their pages aren't there, nor found by search; what is set in them is kept and synced.
        if (!Lite.on && (Feature.Manga.on || Feature.Novels.on)) group(tr("Readers"), count, nav.rowAt) {
            if (Feature.Manga.on) go(Icons.picture, Hue.teal, tr("Manga reader"), null, tr("How pages fit and look, and how they turn")) { Screen.Setting(Part.Manga) }
            if (Feature.Novels.on) go(Icons.book, Hue.amber, tr("Novel reader"), null, tr("Text, paper, and the voice that reads aloud")) { Screen.Setting(Part.Novels) }
        }
        group(tr("App"), count, nav.rowAt) {
            go(Icons.palette, Hue.violet, tr("Appearance"), "${p.room.label}, ${p.accent.label}", tr("Colours, the home screen, and how much moves")) { Screen.Setting(Part.Appearance) }
            go(Part.Features.icon, Part.Features.hue, Part.Features.label, Features.here().let { l -> tr("{1} of {2}", l.count { it.on }, l.size) }, Part.Features.about.orEmpty()) { Screen.Setting(Part.Features) }
            // Nor the Browser, which Streamlah TV has no tab for.
            if (!Lite.on && Feature.Browser.on) go(Icons.globe, Hue.teal, tr("Browser"), p.engineName(), tr("Its search engine, suggestions and tab")) { Screen.Setting(Part.Browser) }
            go(Icons.globe, Hue.blue, tr("Network"), if (p.proxy.isNotEmpty() && store.platform.hasProxy) tr("Proxy") else if (p.dns == Resolver.Off) null else p.dns.label, tr("Secure DNS, a proxy and the GitHub mirror")) { Screen.Setting(Part.Network) }
            go(Icons.options, Hue.slate, tr("Advanced"), null, tr("Logs, kept pictures and reset")) { Screen.Setting(Part.Advanced) }
        }
        group(tr("About"), count, nav.rowAt) {
            versionLine()
            developerLine()
            page(Icons.telegram, Hue.telegram, "Telegram", tr("Join our channel, t.me/streamlah"), "https://t.me/streamlah")
            page(Icons.discord, Hue.discord, "Discord", tr("Talk with us"), "https://discord.gg/8nm4Y8nuhu")
            go(Icons.paper, Hue.slate, tr("Licences"), null, tr("Free software under the GPL-3.0. It comes without any sources of its own")) { Screen.Setting(Part.Licences) }
        }
        // Tapped 7 times quickly, as Android's build number: Private space's line shown, or hidden again. From the third, how many more.
        item {
            var taps by remember { mutableIntStateOf(0) }; var tappedAt by remember { mutableLongStateOf(0L) }
            // No ring around it on a phone or computer, where it is tapped as a secret; a TV's remote needs one to find it.
            val tv = store.platform.isTv
            Box(Modifier.fillMaxWidth().padding(top = 28.dp), Alignment.Center) { Box(Modifier.testTag("settings logo").pressable(12.dp, ring = if (tv) Ink.pandan else Color.Transparent, hoverRing = tv) {
                val t = store.platform.now(); taps = (if (t - tappedAt < 1500) taps else 0) + 1; tappedAt = t
                val left = 7 - taps; val on = p.spaceLine
                when {
                    // The list stays at its end as the line comes or goes above, the logo where it was.
                    left <= 0 -> { taps = 0; store.setPrefs { it.copy(spaceLine = !on) }; nav.settings.requestScrollToItem(nav.settings.layoutInfo.totalItemsCount - 1); store.notice = if (on) tr("Private space is hidden in Settings") else tr("Private space is shown in Settings") }
                    taps >= 3 -> store.notice = if (left == 1) (if (on) tr("One more tap to hide Private space") else tr("One more tap to show Private space")) else if (on) tr("{1} more taps to hide Private space", left) else tr("{1} more taps to show Private space", left)
                }
            }.padding(8.dp)) { Logo(34.dp) } }
        }
    } } }
}

/** A line in a group: a little apart from the one above, and over its neighbours while in focus or under the mouse, so the ring around it shows whole. */
@Composable
private fun Modifier.lineOf(e: End): Modifier = overNeighboursWhenLit().parted(e.after, 60.dp).ownLayer()

/** The line of the page shown beside the list: a bar of the accent at its start. */
private fun Modifier.chosenEdge(): Modifier = drawWithContent {
    drawContent()
    val w = 3.dp.toPx(); val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
    drawRect(Ink.pandan, androidx.compose.ui.geometry.Offset(if (rtl) size.width - w else 0f, size.height * .22f), androidx.compose.ui.geometry.Size(w, size.height * .56f))
}

/** The lines of one group, each told where it lies in it. */
private class Lines { val lines = mutableListOf<@Composable (End) -> Unit>(); val names = mutableListOf<String?>(); fun row(name: String? = null, content: @Composable (End) -> Unit) { lines += content; names += name } }

/** Where each line of the list lies in it, by its name, so the list can be scrolled to one out of sight ([Nav.rowAt]); [count] counts the list's items. */
private fun LazyListScope.group(name: String, count: IntArray? = null, rowAt: MutableMap<String, Int>? = null, build: Lines.() -> Unit) {
    val g = Lines().apply(build)
    if (count != null) { g.names.forEachIndexed { i, n -> if (n != null) rowAt?.set(n, count[0] + 1 + i) }; count[0] += 1 + g.lines.size }
    item { GroupName(name, Modifier.padding(top = 24.dp, bottom = 6.dp)) }
    val n = g.lines.size
    g.lines.forEachIndexed { i, l -> item { l(if (n == 1) End.Only else if (i == 0) End.First else if (i == n - 1) End.Last else End.Middle) } }
}

@Composable
private fun SettingLine(icon: ImageVector, hue: Color, name: String, e: End, value: String? = null, note: String? = null, on: Boolean = false, arrow: Boolean = true, end: ImageVector? = null, modifier: Modifier = Modifier, /** A thin bar beneath its note: 0 to 1, or below 0 for one that runs along. */ below: Float? = null,
    /** The page shown beside the list now. */ chosen: Boolean = false, /** In the list at the side: its value short. */ narrow: Boolean = false, /** Its [note] is said though it opens a page: a result of search, the page it is on. */ say: Boolean = false, onFocus: (() -> Unit)? = null, onClick: () -> Unit) {
    val type = LocalType.current
    if (below != null) return Column(Modifier.lineOf(e).then(modifier).fillMaxWidth().pressable(14.dp, inside = e.ring, onClick = onClick).background(Ink.raised, e.shape).padding(start = 12.dp, end = 14.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            HueTile(icon, hue)
            Column(Modifier.weight(1f)) { Txt(name, type.label); if (note != null) Txt(note, type.small, Modifier.padding(top = 2.dp), if (LocalWide.current) 1 else 2) }
            if (value != null) Txt(value, type.small.copy(color = if (on) Ink.pandan else Ink.mute), Modifier.widthIn(max = 150.dp), 1)
        }
        Box(Modifier.fillMaxWidth().height(4.dp).background(Ink.line, RoundedCornerShape(2.dp))) { Box(Modifier.fillMaxHeight().fillMaxWidth(if (below < 0f) 1f else below).background(Ink.pandan.copy(alpha = if (below < 0f) .5f else 1f), RoundedCornerShape(2.dp))) }
    }
    // Under a computer's mouse its picture grows a touch, and what it is set to brightens.
    var lit by remember { mutableStateOf(false) }
    val big by androidx.compose.animation.core.animateFloatAsState(if (lit && cardLook.motion == Motion.Full) 1.1f else 1f)
    Row(Modifier.lineOf(e).then(modifier).fillMaxWidth().pressable(14.dp, inside = e.ring, onFocus = onFocus, onHover = { lit = it }, onClick = onClick).background(if (chosen) Ink.line else Ink.raised, e.shape).then(if (chosen) Modifier.chosenEdge() else Modifier).padding(start = 14.dp, end = 14.dp, top = 11.dp, bottom = 11.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Box(if (lit || big != 1f) Modifier.graphicsLayer(scaleX = big, scaleY = big) else Modifier) { HueTile(icon, hue, 32.dp) }
        // What a page is for is said on the page: here, its name, what it is set to, and the way in. Lines that open nothing keep their words.
        Column(Modifier.weight(1f)) { Txt(name, settingName(type)); if (note != null && (say || !arrow || end != null)) Txt(note, settingNote(type), Modifier.padding(top = 2.dp), if (LocalWide.current) 1 else 2) }
        if (!arrow && end == null && (value == tr("On") || value == tr("Off"))) Toggle(value == tr("On"))
        else if (value != null) Txt(value, type.small.copy(fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Normal, color = if (on) Ink.pandan else if (lit) Ink.ivory else Ink.mute), Modifier.widthIn(max = if (narrow) 84.dp else 170.dp), 1)
        if (narrow && arrow) {} else if (end != null) Icon(end, 17.dp, Ink.mute) else if (arrow) Icon(Icons.forward, 16.dp, Ink.mute)
    }
}

/** What the player offers while a video plays is set here for every video, and the rest of the app beside it. */
@Composable
fun SettingPage(page: Part, nav: Nav) {
    if (page == Part.Player) return PlayerSettings(nav)
    if (page == Part.Sync) return SyncPage(nav)
    if (page == Part.Remote) return RemoteSettings(nav)
    if (page == Part.Trackers) return TrackersPage(nav)
    if (page == Part.Servers) return ServersPage(nav)
    if (page == Part.Share) return SharePackPage(nav)
    if (page == Part.Models) return ModelsPage(nav)
    if (page == Part.MpvFiles) return MpvFilesPage(nav)
    if (page == Part.Ambient) return AmbientPage(nav)
    if (page == Part.Music) return MusicSettings(nav)
    if (page == Part.Glass) return GlassPage(nav)
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val p = store.prefs
    val edge = if (wide) 28.dp else 20.dp
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    // The line that opened a page over this one (Appearance's Navigation bar, Home rows): kept while that page is shown, so Back
    // comes to it, in the middle of the page, not to the page's first line at its top.
    var opened by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var coming by remember { mutableStateOf(opened != null) }
    val back = remember { FocusRequester() }
    FirstFocus(first, instead = { coming && back.take().also { coming = false } })
    var place by remember { mutableStateOf<SubtitlePlace?>(null) }
    var aiOpen by remember { mutableStateOf(false) }
    // A private space's PIN on this device, being chosen.
    var spacePin by remember { mutableStateOf(false) }
    // Backup and restore: the password a backup is locked with, and one picked that is locked.
    val backupPass = remember { TextFieldState() }; val unlockPass = remember { TextFieldState() }
    val licenceFind = remember { TextFieldState() }; val logFind = remember { TextFieldState() }
    var onlyFaults by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf<String?>(null) }; var opening by remember { mutableStateOf(false) }
    if (store.platform.keys) { var seen by remember { mutableIntStateOf(nav.closedSheet) }; LaunchedEffect(nav.closedSheet) { if (nav.closedSheet != seen) { seen = nav.closedSheet; if (!back.take()) first.take() } } }
    fun mark(name: String) = if (opened == name) Modifier.focusRequester(back) else Modifier
    // A line's picture on a tile of its colour, as on Settings' first page.
    fun tile(icon: androidx.compose.ui.graphics.vector.ImageVector?, hue: Color): (@Composable () -> Unit)? = icon?.let { { SettingIcon(it, hue) } }
    fun <T> LazyListScope.choice(name: String, all: List<T>, now: T, label: (T) -> String, modifier: Modifier = Modifier, about: String? = null, key: String = name, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, hue: Color = Hue.slate, f: (T) -> Unit) =
        item(contentType = SettingRow) { ChoiceLine(name, all, now, label, null, about, modifier.then(mark(key)), { opened = key; nav.sheet = Sheet(name, about, all.map { x -> label(x) to { f(x) } }, all.indexOf(now).coerceAtLeast(0)) }, f, tile(icon, hue)) }
    /** The address of a resolver of one's own; what is wrong with it, or null once it is saved. */
    fun save(url: TextFieldState): String? {
        val u = url.text.toString().trim()
        if (Resolver.Custom.address(u).isEmpty()) return tr("That isn't an https address")
        store.setPrefs { it.copy(dnsUrl = u) }; store.notice = tr("Saved"); return null
    }
    /** The proxy at [t]; none where it is empty. What is wrong with it, or null once it is in use. */
    fun useProxy(t: String): String? {
        val to = proxyAt(t.trim())
        return when {
            t.isBlank() -> { store.setPrefs { it.copy(proxy = "") }; store.notice = tr("No proxy"); null }
            to == null -> tr("Write it as {1} or {2}", "127.0.0.1:10000", "socks5://127.0.0.1:1080")
            else -> { store.setPrefs { it.copy(proxy = to.toString()) }; store.notice = tr("Saved"); null }
        }
    }
    // The Network page: how long each resolver took to answer, by its address (null: no answer); asked again on a test.
    val dnsTimes = remember { mutableStateMapOf<String, Long?>() }
    var dnsRound by remember { mutableIntStateOf(0) }
    if (page == Part.Network && store.platform.hasDns) LaunchedEffect(dnsRound, p.dnsUrl) {
        dnsTimes.clear()
        kotlinx.coroutines.coroutineScope { for (r in Resolver.entries) { val u = r.address(p.dnsUrl); if (u.isNotEmpty()) launch { dnsTimes[u] = store.platform.timeDns(u) } } }
    }
    var looks by remember { mutableIntStateOf(0) }
    var lines by remember { mutableStateOf<List<String>?>(null) }
    if (page == Part.Logs) LaunchedEffect(looks) { lines = store.platform.logs() }
    // Each playlist's channels are counted here: every channel, as Live TV's page has them (Home has its row's alone).
    if (page == Part.Live) LaunchedEffect(Unit) { store.live.start() }
    fun LazyListScope.switch(name: String, on: Boolean, note: String? = null, modifier: Modifier = Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, hue: Color = Hue.slate, set: (Prefs) -> Prefs) =
        item(contentType = SettingRow) { Pick(name, on, value = if (on) tr("On") else tr("Off"), note = note, modifier = modifier, lead = tile(icon, hue)) { store.setPrefs(set) } }
    // Appearance in tabs, as the Player's page: its look, Home, text, and this device. Kept while a page opened from it is shown, for Back.
    var lookTab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    // Found by Settings' search: looked for from the first tab, each in turn, until the one that has it (SeeksFound).
    if (page == Part.Appearance) LaunchedEffect(nav.found) { if (nav.found != null) lookTab = 0 }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 70.dp) { val middle = centred(780.dp, edge); val barred = rememberLazyListState()
        fun toTab(i: Int) { lookTab = i; scope.launch { barred.scrollToItem(0) } }
        key(lookTab) { SeeksFound(nav, barred, if (page != Part.Appearance) null else ({ if (lookTab < LOOK_TABS - 1) { toTab(lookTab + 1); true } else false })) }
        LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp)) { grouped {
        item { SettingHead(page, nav) }
        when (page) {
            Part.Player, Part.Sync, Part.Remote, Part.Trackers, Part.Servers, Part.Share, Part.Models, Part.Ambient, Part.Glass, Part.Music, Part.MpvFiles -> {}
            Part.Live -> {
                    val live = store.live
                    // Which channels the row has: Favourites, or one of the person's own groups, all of it.
                    val groups = p.liveGroups
                    val every = live.allGroups(p)
                    // A playlist or an add-on's channels: on or off; one that didn't load in red, to be tried again.
                    fun feed(key: String, name: String, playlist: Playlist?, icon: androidx.compose.ui.graphics.vector.ImageVector, hue: Color) = item(contentType = SettingRow) {
                        val on = key !in p.liveOff; val n = live.channels.count { it.feed == key }; val failed = live.failed[key]
                        Pick(name, on, value = if (on) tr("On") else tr("Off"), note = failed?.let { tr("It didn't load: {1}", it) } ?: if (n > 0) counted(n, "channel") else playlist?.url?.takeIf { !playlist.kept }, modifier = mark(key),
                            lead = { SettingIcon(if (failed != null) Icons.info else icon, if (failed != null) Hue.red else hue) }) {
                            opened = key
                            val turn = Doing(if (on) tr("Don't use it") else tr("Use it"), Icons.power) { store.setPrefs { it.copy(liveOff = if (on) it.liveOff + key else it.liveOff - key) } }
                            val again = if (failed != null) listOf(Doing(tr("Try again"), Icons.refresh) { live.load() }) else emptyList()
                            when {
                                playlist != null -> nav.sheet = menuOf(name, playlist.url.takeIf { !playlist.kept }, again + listOf(turn, Doing(tr("Remove it"), Icons.bin, danger = true) { live.remove(playlist) }), art = signArt(icon, hue))
                                failed != null -> nav.sheet = menuOf(name, null, again + turn, art = signArt(icon, hue))
                                else -> turn.run()
                            }
                        }
                    }
                    fun fromFile() { opened = "file"; store.pickText { text -> scope.launch { store.notice = live.addFile(text) } } }
                    val n = live.channels.size; val lists = store.saved.playlists.size
                    val empty = n == 0 && lists == 0 && store.liveSources.isEmpty()
                    // Nothing yet: the two ways in, the easy one first. Else how many channels, playlists and groups there are.
                    if (empty) {
                        item { EmptyStart(Icons.tv, Hue.blue, tr("No channels yet"), tr("Free channels by country take one tap. Or bring a playlist of your own.")) }
                        item { Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max).padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
                            StartTile(Icons.globe, Hue.green, tr("Free channels by country"), tr("Choose countries, and their free channels are added"), Modifier.weight(1f).fillMaxHeight().then(mark("countries")).focusRequester(first), main = true) { opened = "countries"; nav.push(Screen.LiveCountries()) }
                            StartTile(Icons.folder, Hue.violet, tr("From a file"), tr("A playlist (.m3u) on this device"), Modifier.weight(1f).fillMaxHeight().then(mark("file"))) { fromFile() }
                        } }
                    } else item { Counts(listOf(groupedNumber(n) to tr("Channels"), "$lists" to tr("Playlists"), "${groups.size}" to tr("Your groups"))) }
                    heading(tr("Playlists"))
                    if (!empty) item(contentType = SettingRow) { Pick(tr("Free channels by country"), false, note = tr("Choose countries, and their free channels are added"), icon = Icons.forward, modifier = mark("countries").focusRequester(first), lead = tile(Icons.globe, Hue.green)) { opened = "countries"; nav.push(Screen.LiveCountries()) } }
                    for (x in store.saved.playlists) feed(x.url, x.flagged, x, Icons.paper, Hue.violet)
                    item(contentType = SettingRow) {
                        val url = remember { TextFieldState() }
                        var adding by remember { mutableStateOf(false) }
                        fun add() { if (!adding) scope.launch { adding = true; try { store.notice = live.add(url.text.toString()); if (store.saved.playlists.any { it.url == url.text.toString().trim() }) url.edit { replace(0, length, "") } } finally { adding = false } } }
                        FieldLine {
                            Field(url, tr("Address of a playlist (.m3u)"), Modifier.weight(1f), ImeAction.Done, ground = Ink.well, icon = Icons.link) { add() }
                            Button(if (adding) tr("Checking") else tr("Add"), null, Look.Primary) { add() }
                        }
                    }
                    if (!empty) item(contentType = SettingRow) { Pick(tr("From a file"), false, icon = Icons.forward, modifier = mark("file"), lead = tile(Icons.folder, Hue.violet)) { fromFile() } }
                    heading(tr("Add-ons and extensions"))
                    val sources = store.liveSources
                    if (sources.isEmpty()) told(Icons.puzzle, Hue.teal, tr("Those with live channels show here, to use or not."))
                    for (x in sources) feed(x.id, x.name, null, Icons.puzzle, Hue.teal)
                    // Jellyfin and Emby: their Live TV comes by itself, with its own guide.
                    heading(tr("Live TV from your servers"))
                    val servers = live.servers.filter { s -> live.channels.any { it.feed == s.sourceId } || live.failed[s.sourceId] != null }
                    if (servers.isEmpty()) told(Icons.server, Hue.blue, tr("A Jellyfin or Emby server added in Media servers brings its Live TV here by itself."))
                    for (x in servers) feed(x.sourceId, x.shown, null, Icons.server, Hue.blue)
                    heading(tr("Guide"))
                    val guide = live.guide
                    switch(tr("Programme guide"), p.liveGuide, tr("What is on, under channels and in the player, and Live TV's Guide"), icon = Icons.clock, hue = Hue.amber) { it.copy(liveGuide = !it.liveGuide) }
                    if (p.liveGuide) {
                        // Each guide: the playlists' own (named in them) and the person's, with how many channels it has a guide for.
                        val named = store.saved.playlists.flatMap { pl -> live.listGuides[pl.url].orEmpty().map { it to pl } }.distinctBy { it.first }
                        val own = p.liveGuides.filter { a -> named.none { it.first == a } }
                        fun line(a: String, from: Playlist?) = item(contentType = SettingRow) {
                            val said = guide.said[a]
                            val note = said?.failed?.let { tr("It didn't load: {1}", it) } ?: listOfNotNull(from?.let { tr("From {1}", it.label) }, said?.let { tr("{1} of {2} channels have a guide", it.matched, it.channels) }).joinToString("  ·  ").ifEmpty { null }
                            Pick(hostIn(a) ?: a, false, note = note, modifier = mark("guide " + a), lead = { SettingIcon(if (said?.failed != null) Icons.info else Icons.clock, if (said?.failed != null) Hue.red else Hue.amber) }) {
                                opened = "guide " + a
                                nav.sheet = menuOf(hostIn(a) ?: a, a, listOf(Doing(tr("Try again"), Icons.refresh) { guide.load(force = true) },
                                    if (from != null) null else Doing(tr("Remove it"), Icons.bin, danger = true) { guide.remove(a) }), art = signArt(Icons.clock, Hue.amber))
                            }
                        }
                        for ((a, pl) in named) line(a, pl)
                        for (a in own) line(a, null)
                        item(contentType = SettingRow) {
                            val url = remember { TextFieldState() }
                            var adding by remember { mutableStateOf(false) }
                            fun add() { if (!adding) scope.launch { adding = true; try { store.notice = guide.add(url.text.toString()); if (url.text.toString().trim() in store.prefs.liveGuides) url.edit { replace(0, length, "") } } finally { adding = false } } }
                            FieldLine {
                                Field(url, tr("Guide address (XMLTV, .xml or .xml.gz)"), Modifier.weight(1f), ImeAction.Done, ground = Ink.well, icon = Icons.link) { add() }
                                Button(if (adding) tr("Checking") else tr("Add"), null, Look.Primary) { add() }
                            }
                        }
                        aside(tr("Your servers' own guides come with their channels. Hold a channel to choose its guide where its name doesn't match."), top = 10.dp)
                    }
                    // A TV's remote and a computer's keyboard have the keys for it (ChannelSurf.kt), each its own choice.
                    if (store.platform.isTv || store.platform.hasWindow) {
                        heading(tr("Changing channels"))
                        switch(tr("Change channels like a TV"), store.surfs, if (!store.platform.isTv) tr("While a channel plays: Up and Down change it, Left lists the channels, a number goes to one, 0 to the last one. The sound is Shift with Up and Down, or the mouse wheel") else tr("While a channel plays: Up and Down change it, Left lists the channels, a number goes to one. OK opens the controls, held it brings number keys"), icon = Icons.tv, hue = Hue.red) { it.copy(orders = if (store.platform.isTv) it.orders.copy(surf = !it.orders.surf) else it.orders.copy(surfDesk = !it.orders.surfDesk)) }
                        if (store.surfs) {
                            choice(tr("Channel numbers"), listOf(false, true), p.orders.listNumbers, { if (it) tr("From the playlist") else tr("Favourites first") }, icon = Icons.lines, hue = Hue.blue) { on -> store.setPrefs { it.copy(orders = it.orders.copy(listNumbers = on)) } }
                            aside(if (p.orders.listNumbers) tr("The numbers your playlist or server gives. Channels without one start at {1}.", REST_FROM) else tr("Your favourites are 1, 2, 3, in your order. The other channels start at {1}.", REST_FROM))
                        }
                    }
                    heading(tr("Your groups"))
                    // As chips, each with how many channels it has; none yet: how a group is made.
                    if (groups.isEmpty()) item(contentType = SettingRow) { Pick(tr("New group"), false, note = tr("Hold a channel to add it to a group, and show the group on Home"), icon = Icons.plus, modifier = mark("new group")) { opened = "new group"; nav.naming = Naming(group = true) } }
                    else item(contentType = SettingRow) { ChipCard {
                        for (g in groups) Chip(g.name + "  ·  " + groupedNumber(g.keys.size), false, mark("group " + g.id)) { opened = "group " + g.id; live.heldGroup(g, nav) }
                        Chip(tr("New group"), false, mark("new group"), icon = Icons.plus) { opened = "new group"; nav.naming = Naming(group = true) }
                    } }
                    heading(tr("On Home"))
                    switch(tr("Live TV on Home"), p.liveHome, tr("A row of channels under the banner. Hold one to put it first"), icon = Icons.home, hue = Hue.green) { it.copy(liveHome = !it.liveHome) }
                    if (p.liveHome && groups.isNotEmpty()) choice(tr("Channels in the row"), every.map { it.id }, live.rowGroup(p).id, { id -> every.firstOrNull { it.id == id }?.name.orEmpty() }, icon = Icons.tv, hue = Hue.red) { id -> store.setPrefs { it.copy(liveRowFrom = id) } }
                    // Square or round, as a picture of each: on Home and in Live TV.
                    item(contentType = SettingRow) { PictureTiles(tr("Shape of channels"), listOf(false, true), p.liveRound, { if (it) tr("Round") else tr("Square") }, note = tr("On Home and in Live TV"), height = 40.dp, picture = { x, _ -> ChannelsPicture(x) }) { x -> store.setPrefs { it.copy(liveRound = x) } } }
                    aside(tr("Hold a channel on Home to move it or take it off Home, or in View more to add it to Favourites or a group."), top = 14.dp)
            }
            Part.Watching -> {
                    // How much this profile has watched, on all its devices, as its frames count it.
                    item { val f = remember(store.saved.watched, store.saved.tallies) { store.frames.facts() }; WatchedCard(f, p.history) }
                    heading(tr("History"))
                    switch(tr("Keep what I watch"), p.history,
                        // Off, it was only said what isn't kept in lists: videos starting over looked like a fault (issue 62).
                        if (p.history) tr("Keep watching, and the marks on episodes") else tr("Off: every video starts from the beginning, and nothing goes in Keep watching"), Modifier.focusRequester(first), Icons.clock, Hue.green) { it.copy(history = !it.history) }
                    switch(tr("Ask before moving my place"), p.orders.askPlace, tr("Opening an episode or chapter out of order asks first: preview it, or go on from there"), icon = eyeOn, hue = Hue.violet) { it.copy(orders = it.orders.copy(askPlace = !it.orders.askPlace)) }
                    switch(tr("From your trackers too"), p.orders.trackers, tr("What AniList, Trakt and the others say you are partway through, in Keep watching and Keep reading"), icon = Icons.pulse, hue = Hue.pink) { it.copy(orders = it.orders.copy(trackers = !it.orders.trackers)) }
                    switch(tr("Look for new episodes"), p.checkNew, tr("Of shows you are caught up with, at most every six hours"), icon = Icons.refresh, hue = Hue.blue) { it.copy(checkNew = !it.checkNew) }
                    // Notifications of what is new (NewNotices.kt): where the device shows them.
                    if (store.platform.hasNotifications) switch(tr("Notify me of new episodes"), p.notifyNew,
                        if (p.notifyNew && !store.platform.notifies) tr("Notifications are off for Streamlah in this device's settings")
                        else if (store.platform.checksClosed) tr("And chapters, of what you saved or are watching, also while the app is closed")
                        else tr("And chapters, of what you saved or are watching, while the app is open"), icon = Icons.bell, hue = Hue.amber) { it.copy(notifyNew = !it.notifyNew) }
                    // Each profile's own settings (how it watches and reads, its Home, its language), or one set for all of them.
                    heading(tr("Each profile's settings"))
                    item { SlidingChoice(listOf(tr("Each their own"), tr("Shared")), if (p.profileSettings) 0 else 1, Modifier.fillMaxWidth(), fill = true) { i -> store.setPrefs { it.copy(profileSettings = i == 0) } } }
                    aside(if (p.profileSettings) tr("Every profile keeps its own sound and subtitle languages, autoplay, speed, reader, Home, Live TV favourites, app language and NSFW. Each still syncs to all its devices.")
                        else tr("One set for every profile: a change in any profile changes them all."), top = 6.dp)
                    heading(tr("Library"))
                    if (p.categories) switch(tr("Every kind in one Library"), p.orders.oneLibrary, tr("Films, anime, manga and novels side by side, whichever category you are in"), icon = Icons.library, hue = Hue.violet) { it.copy(orders = it.orders.copy(oneLibrary = !it.orders.oneLibrary)) }
                    item(contentType = SettingRow) { Pick(tr("Shelves of the Library"), false, value = shelvesShown(store), note = tr("Hide and rearrange kinds, trackers and collections"), modifier = mark("shelves"), lead = tile(Icons.lines, Hue.blue)) { opened = "shelves"; nav.libraryShelves = true } }
                    // The library's update (LibraryUpdate.kt): this device's, as it asks the sources.
                    heading(tr("New chapters"))
                    choice(tr("Update the library"), libraryEvery, p.libraryEvery, ::everyLabel, about = if (store.platform.checksClosed && p.notifyNew) tr("Saved manga and novels are checked for new chapters, also while the app is closed. Their unread count shows on their poster, the new chapters under Library, Updates.")
                        else tr("Saved manga and novels are checked for new chapters while the app is open. Their unread count shows on their poster, the new chapters under Library, Updates."), icon = Icons.book, hue = Hue.pink) { x -> store.setPrefs { it.copy(libraryEvery = x) } }
                    switch(tr("Skip finished titles"), p.librarySkipEnded, tr("Those their source says are complete"), icon = Icons.check, hue = Hue.green) { it.copy(librarySkipEnded = !it.librarySkipEnded) }
                    item(contentType = SettingRow) { Pick(tr("Collections to update"), false, value = updatedCount(store), modifier = mark("which update"), lead = tile(Icons.library, Hue.blue)) { opened = "which update"; nav.whichUpdate = true } }
                    // Streamlah TV has no bell.
                    if (!Lite.on) switch(tr("Unread count on Updates"), p.orders.updatesCount, tr("How many new chapters you haven't read, on the bell in the Library"), icon = Icons.bell, hue = Hue.amber) { it.copy(orders = it.orders.copy(updatesCount = !it.orders.updatesCount)) }
                    heading(tr("Search"))
                    switch(tr("Suggest titles while I type"), p.hints, tr("Asks IMDb with what is in the search box"), icon = Icons.sparkle, hue = Hue.amber) { it.copy(hints = !it.hints) }
                    if (store.saved.searches.isNotEmpty()) item(contentType = SettingRow) { Pick(tr("Clear my searches"), false, value = "${store.saved.searches.size}", lead = tile(Icons.search, Hue.slate)) { store.clearSearches(); store.notice = tr("Cleared") } }
                    if (store.platform.tellsDiscord) { heading("Discord"); switch(tr("Show on Discord"), p.discord, tr("Your friends there see what you watch and read, while Discord is open on this computer"), icon = Icons.discord, hue = Hue.discord) { it.copy(discord = !it.discord) } }
                    // What can't be undone, alone at the end, in red.
                    item { Spacer(Modifier.height(10.dp)) }
                    item(contentType = SettingRow) { DangerLine(tr("Clear what I watched"), mark("clear")) {
                        opened = "clear"
                        nav.sheet = Sheet(tr("Clear what you watched?"), tr("Keep watching and every episode's mark go. My list stays."), listOf(tr("Keep it") to {}, tr("Clear it") to { store.clearHistory(); store.notice = tr("Cleared") }))
                    } }
            }
            Part.Backup -> {
                    fun restoreFrom(b: Backup?) {
                        val plan = b?.let { store.planRestore(it) }
                        if (plan == null) nav.sheet = Sheet(tr("Restore"), tr("That isn't a Streamlah backup"), listOf(tr("Done") to {}))
                        else {
                            // The app's own to finish, not this page's: left meanwhile (Back, Home, a question over it), the lists were in and the extensions never came.
                            fun finish(install: Boolean) = store.scope.launch {
                                store.notice = tr("Restoring…")
                                val said = store.restore(plan, install)
                                store.notice = null
                                nav.sheet = Sheet(tr("Restore"), said, listOf(tr("Done") to {}))
                            }
                            val names = (plan.install.map { it.second.name } + plan.elsewhere).distinct()
                            if (names.isEmpty()) finish(false)
                            else nav.sheet = Sheet(tr("Install its extensions too?"), tr("The backup has extensions that aren't installed here: {1}", names.joinToString(", ")),
                                listOf(tr("Install and restore") to { finish(true) }, tr("Restore without them") to { finish(false) }))
                        }
                    }
                    fun backUp() {
                        opened = "backup"
                        scope.launch {
                            val password = backupPass.text.toString()
                            if (password.isNotEmpty()) store.notice = tr("Locking it with your password…")
                            val lost = { store.notice = tr("The file couldn't be kept") }
                            // Said where it can't be made, too large for this device's memory among them: never taken for one that was.
                            val text = try { store.backup(password) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { lost(); return@launch }
                            val left = password.isEmpty() && store.signedIn()
                            val asking = store.platform.saveFile("Streamlah-backup-${store.platform.todayAt()}.json", text, lost, store.backupPlace()) { store.notice = if (password.isNotEmpty()) tr("Backed up, locked with your password") else if (left) tr("Backed up without your sign-ins. Set a password to keep them in it") else tr("Backed up") }
                            if (!asking) store.notice = tr("This device has nothing to choose a file with")
                        }
                    }
                    fun restore() {
                        opened = "restore"
                        store.pickText(store.backupPlace()) { text -> scope.launch {
                            // A large one takes a while to read: not on the screen's own thread.
                            val b = withContext(Dispatchers.Default) { parseBackup(text) }
                            if (b == null && withContext(Dispatchers.Default) { lockedBackup(text) }) { locked = text; unlockPass.clearText() } else { locked = null; restoreFrom(b) }
                        } }
                    }
                    item {
                        val withPass = backupPass.text.isNotEmpty()
                        BigTiles(
                            BigTile(Icons.box, tr("Back up"), tr("Saves My list, Keep watching, your lists, profiles, extensions and settings in one file"), true, if (withPass) tr("Locked with your password") else null, Modifier.focusRequester(first).then(mark("backup"))) { backUp() },
                            BigTile(Icons.refresh, tr("Restore"), tr("From a Streamlah backup. What is here stays, and what the backup has is added"), false, null, mark("restore")) { restore() },
                        )
                    }
                    locked?.let { text -> item {
                        fun open() { if (!opening) scope.launch {
                            opening = true
                            try {
                                val found = withContext(Dispatchers.Default) { unlockBackup(text, unlockPass.text.toString()) }
                                if (found == null) store.notice = tr("That password doesn't open this backup") else { locked = null; restoreFrom(found.backup) }
                            } finally { opening = false }
                        } }
                        Column(Modifier.padding(6.dp), Arrangement.spacedBy(8.dp)) {
                            Txt(tr("This backup is locked with a password."), type.small, maxLines = 3)
                            Row(Modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                Field(unlockPass, tr("Password of the backup"), Modifier.weight(1f), ImeAction.Done, hidden = true) { open() }
                                Button(if (opening) tr("One moment") else tr("Unlock"), null, Look.Primary) { open() }
                            }
                        }
                    } }
                    if (store.ownBooks.books.isNotEmpty()) item(contentType = SettingRow) { Pick(tr("Books in the backup"), store.booksInBackup, value = if (store.booksInBackup) tr("On") else tr("Off"), note = tr("The files of your EPUB books of up to 10 MB each: {1} here. Larger ones are named only", sizeText(store.ownBooks.backupBytes())), modifier = mark("books")) { opened = "books"; store.booksInBackup = !store.booksInBackup } }
                    heading(tr("Password"))
                    item { PasswordCard(backupPass) }
                    heading(tr("From other apps"))
                    item(contentType = SettingRow) { Pick(tr("Import from CloudStream"), false, modifier = mark("cloudstream"), note = tr("Keep watching and bookmarks from a CloudStream backup. Make one in CloudStream: Settings, Updates and Backup, Back up data")) {
                        opened = "cloudstream"
                        store.pickText { text ->
                            store.notice = tr("Importing…")
                            scope.launch {
                                val found = withContext(Dispatchers.Default) { parseCloudStreamBackup(text) }
                                if (found == null) { store.notice = null; nav.sheet = Sheet(tr("Import from CloudStream"), tr("That isn't a CloudStream backup"), listOf(tr("Done") to {})); return@launch }
                                fun bring(b: CloudStreamBackup) = scope.launch {
                                    store.notice = tr("Importing…")
                                    val plan = store.planCloudStream(b)
                                    fun finish(install: Boolean) = store.scope.launch {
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
                                // Only the account in use was brought, and nothing said of the others.
                                if (found.accounts.size < 2) bring(found)
                                else {
                                    store.notice = null
                                    nav.sheet = Sheet(tr("Which CloudStream accounts?"), tr("This backup has more than one account with titles in it. What you choose is added to this profile."),
                                        listOf(tr("All accounts") to { bring(found.of(found.accounts)); Unit }) + found.accounts.map { a -> "${a.name} · ${counted(a.titles, "title")}" to { bring(found.of(listOf(a))); Unit } })
                                }
                            }
                        }
                    } }
                    /** Another app's library, from its backup: read, then shown on its own page. */
                    fun library(line: String, ends: Set<String>, not: String) {
                        opened = line
                        // One under way, or waiting for the space's password: its page again.
                        if (store.mihon?.phase.let { it == MihonPhase.Working || it == MihonPhase.Asking }) { nav.push(Screen.FromMihon); return }
                        val picking = store.platform.pickBytes(ends) { bytes ->
                            store.notice = tr("One moment")
                            scope.launch {
                                val (plan, why) = try { store.planMihon(bytes) to not } catch (e: EngineError) { null to (e.message ?: "") }
                                store.notice = null
                                if (plan == null) { nav.sheet = Sheet(tr("Import your library"), why, listOf(tr("Done") to {})); return@launch }
                                // What it holds, on its own page, before anything is added.
                                store.mihon = MihonImport(plan, store.canDropForSpace())
                                nav.push(Screen.FromMihon)
                            }
                        }
                        if (!picking) store.notice = tr("This device has nothing to choose a file with")
                    }
                    item(contentType = SettingRow) { Pick(tr("Import from Mihon, Aniyomi or Kototoro"), false, modifier = mark("mihon"), note = tr("Your library, its categories and what you read or watched, from a backup of one of these or an app made from it. Make one in Mihon or Aniyomi: Settings, Data and storage, Create backup. In Kototoro: Settings, Backup and restore, Backup")) {
                        library("mihon", setOf(".tachibk", ".aniyomibk", ".proto.gz", ".zip"), tr("That isn't a backup of Mihon, Aniyomi or Kototoro"))
                    } }
                    item(contentType = SettingRow) { Pick(tr("Import from QuickNovel"), false, modifier = mark("quicknovel"), note = tr("Your novels, their shelves and the chapter you were at, from a QuickNovel backup. Make one in QuickNovel: Settings, Backup data")) {
                        library("quicknovel", setOf(".txt", ".json"), tr("That isn't a QuickNovel backup"))
                    } }
                    item(contentType = SettingRow) {
                        LaunchedEffect(store.saved.profile) { store.loadNuvio() }
                        val have = store.nuvio
                        Pick(tr("Import a Nuvio collection"), false, value = if (have.isEmpty()) null else tr("{1} rows", have.size), modifier = mark("nuvio"), note = tr("Rows of folders from a collection file of Nuvio's, as Kaptain's Collection makes them. They show in Explore, among films and shows")) {
                            opened = "nuvio"
                            fun pick() { store.pickText { text -> scope.launch {
                                store.notice = tr("Importing…")
                                val rows = store.importNuvio(text)
                                store.notice = null
                                nav.sheet = Sheet(tr("Import a Nuvio collection"), if (rows == null) tr("That isn't a Nuvio collection") else nuvioSaid(store, rows), listOf(tr("Done") to {}))
                            } } }
                            if (have.isEmpty()) pick()
                            else nav.sheet = menuOf(tr("Nuvio collection"), null, listOf(
                                Doing(tr("Import another"), Icons.plus) { pick() }, Doing(tr("Remove it"), Icons.bin, danger = true) { scope.launch { store.dropNuvio() } }),
                                note = tr("{1} rows and {2} folders, in Explore among films and shows.", have.size, have.folders()), art = signArt(Icons.library))
                        }
                    }
            }
            Part.Appearance -> {
                    val tv = store.platform.isTv
                    // Its tabs: the page was long. They take the focus first.
                    item { SettingTabs(listOf(tr("Theme"), tr("Home"), tr("Text"), tr("This device")), lookTab, Modifier.padding(top = 6.dp), first) { toTab(it) } }
                    when (lookTab) {
                    0 -> {
                    // How it looks with what is set, as each is chosen.
                    item { LookPreview(p, Modifier.padding(top = 10.dp)) }
                    if (store.profiles.size > 1) aside(tr("This is {1}'s look. Each profile keeps its own", store.profile.label), top = 8.dp)
                    heading(tr("Theme"))
                    item { ThemeTiles(p.room, p.accent, p.glassy, mark("theme")) { x -> opened = "theme"; store.wear { it.copy(room = x, accent = if (x == Room.Pink && it.accent == Accent.Lime) Accent.Pink else it.accent,
                        // A Christmas room picked by hand still steps back on the 26th; another look chosen is the person's own word.
                        roomBack = if (x.seasonal) it.roomBack ?: it.room.takeIf { r -> !r.seasonal } else null, accentBack = if (x.seasonal) it.accentBack ?: it.accent else null) } } }
                    heading(tr("Your themes"))
                    item { OwnThemeTiles(p, nav) }
                    if (p.themes.isNotEmpty() || p.room == Room.Custom) aside(tr("Press the one in use again, or hold one, to change it"))
                    // Each on a page of its own, seen as it is set (Discord, KnightX).
                    item(contentType = SettingRow) { Pick(tr("Ambient light"), false, value = if (Lite.on) (if (p.lights.bars.on) tr("On") else tr("Off")) else p.lights.pages.look.label, note = if (Lite.on) tr("A glow of the picture in a video's black bars") else tr("Pages lit by a title's picture, and a glow in a video's black bars"), modifier = mark("ambient")) { opened = "ambient"; nav.openSetting(Part.Ambient) } }
                    item(contentType = SettingRow) { Pick(tr("Liquid glass"), false, value = if (p.room == Room.Glass || p.glassy) p.lights.glass.look.label else tr("Off"), note = tr("Bars, cards and menus as glass, on any theme"), modifier = mark("glass")) { opened = "glass"; nav.openSetting(Part.Glass) } }
                    if (Feature.Music.on) item(contentType = SettingRow) { Pick(tr("Music player's look"), false, value = store.music.tones.let { it.own?.name ?: it.style.scene.label }, note = tr("A record, a print, big words, or one of your own"), modifier = mark("music look")) { opened = "music look"; nav.openSetting(Part.Music) } }
                    switch(tr("Light by day, dark at night"), p.timed, tr("Light from 7 in the morning; at 7 in the evening, the dark theme chosen, or Dark")) { it.copy(timed = !it.timed) }
                    // Not a profile's: the app's, as it starts, before any profile is chosen (issue 41).
                    switch(tr("Opening animation"), p.app.opening, tr("Your app icon in glass and a sweep of light as Streamlah starts")) { it.copy(app = it.app.copy(opening = !it.app.opening)) }
                    // Never on a TV: its switch isn't there either; nor after Christmas (from the 26th), as it does nothing until the next.
                    if (!tv && snowSeason(store.platform.today())) switch(tr("Snow at Christmas"), p.snow, tr("A few faint snowflakes drift down from 1 to 25 December")) { it.copy(snow = !it.snow) }
                    // The rest of the season, until the 25th; a TV keeps only the films and the days.
                    if (snowSeason(store.platform.today())) switch(tr("Christmas touches"), p.christmas, tr("A Santa hat, fairy lights, Christmas films and the days to the 25th; gone on the 26th")) { it.copy(christmas = !it.christmas) }
                    aside(tr("Each profile keeps its own theme and colour: switching profile switches the look"))
                    heading(tr("Colour"))
                    // With a theme of their own, its accent: the dot is its colour from then on.
                    item { ColourDots(p.accent) { x -> store.setPrefs { s -> s.withAccent(x) } } }
                    // The app in the colour of the category in use, each category's colour the person's to choose (Discord: Roni).
                    if (p.categories) {
                        switch(tr("Colour by media"), p.mediaColours, tr("Movies, Shorts, Anime and the rest each turn the whole app their own colour when chosen")) { it.copy(mediaColours = !it.mediaColours) }
                        if (p.mediaColours) item { MediaColours(p) { m, h -> store.setPrefs { s -> s.copy(mediaTints = if (h == m.tint) s.mediaTints - m.name else s.mediaTints + (m.name to h)) } } }
                    }
                    // Not a profile's: the app's, on every device of the person's (sync). A TV keeps its banner.
                    if (store.platform.iconChoice) {
                        heading(tr("App icon"))
                        item { AppIconTiles(p.appIcon) { x -> store.setPrefs { it.copy(app = it.app.copy(icon = x)) } } }
                        val pl = store.platform
                        when {
                            !pl.christmasIcon -> aside(tr("It changes when you leave Streamlah. Some home screens take the old one away: add it again from your apps"))
                            pl.hasWindow -> aside(tr("Shown in the Dock or taskbar while Streamlah is open"))
                        }
                        if (pl.christmasIcon && snowSeason(pl.today())) aside(tr("Classic wears antlers until the 25th"))
                    }
                    heading(tr("Share a look"))
                    item { ShareLookCard(p, if (store.friends.book().friends.isNotEmpty()) ({ sendLook(store, nav) }) else null) { look -> store.setPrefs { LookCode.tried(it, look, store.platform) }; store.notice = tr("Look changed") } }
                    item(contentType = SettingRow) { Pick(tr("Share your theme with a link"), false, note = tr("With your cards and letters, beside anything else you choose")) { nav.sharing = ShareFrom.Theme; nav.openSetting(Part.Share) } }
                    }
                    1 -> {
                    item { LookPreview(p, Modifier.padding(top = 10.dp)) }
                    heading(tr("Home"))
                    // The bar's own page: where the app starts, how the bar looks, and which tabs are in it.
                    item(contentType = SettingRow) { Pick(tr("Navigation bar"), false, value = p.tabs(store.platform.mobile).filter { it != Tab.Settings }.joinToString(", ") { it.label }, modifier = mark("tabs")) { opened = "tabs"; nav.openSetting(Part.Tabs) } }
                    // What is on Home below the banner, in what order, and what is hidden.
                    item(contentType = SettingRow) { Pick(tr("Home rows"), false, value = store.friendLines().let { f -> p.homeLines(store.current?.id, store.rows.map { it.name }, f).filter { !Lite.on || onLiteHome(it) }.let { all -> tr("{1} of {2} shown", all.count { !p.hidden(store.current?.id, it, f) }, all.size) } }, modifier = mark("home rows")) { opened = "home rows"; nav.openSetting(Part.HomeRows) } }
                    // A phone's bar at the top of Home and Explore, as the page scrolls.
                    if (store.platform.mobile && !wide && !tv) choice(tr("Top bar"), TopBar.entries, p.topBar, { it.label }, about = tr("The bar with your profile and the source at the top of Home and Explore, as you scroll")) { x -> store.setPrefs { it.copy(topBar = x) } }
                    // Search at the top of Home, kept to its source.
                    switch(tr("Search on Home"), p.orders.homeSearch, tr("A search button at the top of Home that looks only in the source you're in")) { it.copy(orders = it.orders.copy(homeSearch = !it.orders.homeSearch)) }
                    // What Search shows: each title once, or a row a source as it was.
                    choice(tr("Search results"), listOf(false, true), p.orders.rowsSearch, { if (it) tr("A row for each source") else tr("Each title once") }, about = tr("Each title once asks your best sources first, then the others. A row for each source is Search as it was before")) { x -> store.setPrefs { it.copy(orders = it.orders.copy(rowsSearch = x)) } }
                    // Streamlah TV's own: a remote's keys on its Search, and the categories in its Home's top line.
                    if (Lite.on) switch(tr("Keys on the Search page"), p.orders.tvKeys, tr("Letters to press with the remote. Off, only the search box, for the TV's own keyboard or a remote app's")) { it.copy(orders = it.orders.copy(tvKeys = !it.orders.tvKeys)) }
                    if (Lite.on && p.categories) switch(tr("Categories on Home"), p.orders.homeKinds, tr("Your categories at the top. Off, press Home's button while on Home to change")) { it.copy(orders = it.orders.copy(homeKinds = !it.orders.homeKinds)) }
                    // Wide screens: Home as it is, or the title in focus filling its top (Spotlight), where the banner has no place.
                    if (wide && store.platform.spotlights && !Lite.on) choice(tr("Home style"), HomeStyle.entries, p.homeStyle, { it.label }, about = tr("Spotlight: the title you are on fills the top of Home, and the rows step up under it one at a time")) { x -> store.setPrefs { it.copy(homeStyle = x) } }
                    // Big, low, or none.
                    val bannerNow = if (!p.banner) null else p.bannerSize
                    if (!wide || !store.platform.spotlights || Lite.on || p.homeStyle != HomeStyle.Spotlight) choice(tr("Banner"), listOf(BannerSize.Big, BannerSize.Low, null), bannerNow, { it?.label ?: tr("Off") }, about = tr("The large pictures at the top of Home")) { x -> store.setPrefs { it.copy(banner = x != null, bannerSize = x ?: it.bannerSize) } }
                    choice(tr("Spacing"), listOf(false, true), p.compact, { if (it) tr("Compact") else tr("Comfortable") }, about = tr("Compact puts rows and cards closer together, so more fits on the screen")) { x -> store.setPrefs { it.copy(compact = x) } }
                    if (tv) switch(tr("Names of round buttons"), p.focusNames, tr("Shown while the remote is on one, on a title's page and in the player's bar")) { it.copy(focusNames = !it.focusNames) }
                    switch(tr("Hide spoilers"), p.spoilers, tr("Episodes you haven't watched have their picture blurred and only their number for a name")) { it.copy(spoilers = !it.spoilers) }
                    // Its own page, as the bar's: what a title's page does.
                    item(contentType = SettingRow) { Pick(tr("Title page"), false, value = if (p.heroTrailers) tr("Trailers on") else tr("Trailers off"), modifier = mark("title page")) { opened = "title page"; nav.openSetting(Part.TitlePage) } }
                    heading(tr("Cards"))
                    choice(tr("Poster size"), posterSizes, p.posterSizeOn(store.platform), { tr("{1}%", it) }, about = tr("TVs, phones and computers each keep their own. A source can have its own too: hold it where sources are chosen")) { x -> store.setPrefs { it.withPosterSize(store.platform, x) } }
                    if (store.platform.isTv) {
                        choice(tr("Keep watching size"), listOf(0) + posterSizes, p.posters.watchSize, { if (it == 0) tr("Automatic") else tr("{1}%", it) }, about = tr("Automatic is as big as Poster size, up to {1}%", WATCH_MOST)) { x -> store.setPrefs { it.copy(posters = it.posters.copy(watchSize = x)) } }
                        choice(tr("Search and Library size"), listOf(0) + posterSizes, p.posters.gridSize, { if (it == 0) tr("Automatic") else tr("{1}%", it) }, about = tr("Posters on pages full of them. Automatic is as big as Poster size, up to {1}%", GRID_MOST)) { x -> store.setPrefs { it.copy(posters = it.posters.copy(gridSize = x)) } }
                    }
                    choice(tr("Corners"), Corners.entries, p.corners, { it.label }) { x -> store.setPrefs { it.copy(corners = x) } }
                    choice(tr("Titles"), Names.entries, p.names, { it.label }) { x -> store.setPrefs { it.copy(names = x) } }
                    choice(tr("Keep watching"), WatchCards.entries, p.cards(store.platform), { it.label }) { x -> store.setPrefs { it.copy(watchCards = x) } }
                    switch(tr("Say where a title continues"), p.sayElsewhere, tr("After the player, a note when what you watched waits in another category's Keep watching")) { it.copy(sayElsewhere = !it.sayElsewhere) }
                    switch(tr("Tags on posters"), p.tags, tr("HD, 4K, CAM, DUB and SUB, where the source tells")) { it.copy(posters = it.posters.copy(tags = !it.tags)) }
                    switch(tr("Scores on posters"), p.posters.scores, tr("The star and score at a poster's corner, where the source gives one")) { it.copy(posters = it.posters.copy(scores = !it.posters.scores)) }
                    choice(tr("Watched titles"), SeenLook.entries, p.posters.seen, { it.label }, about = tr("How posters look once you finished the title here, or it is Completed on a tracker")) { x -> store.setPrefs { it.copy(posters = it.posters.copy(seen = x)) } }
                    // Issue 53: off at first.
                    switch(tr("Tags from a title's full name"), p.posters.nameTags, tr("Languages, parts or episodes, and quality, where the site writes them in a title's name")) { it.copy(posters = it.posters.copy(nameTags = !it.posters.nameTags)) }
                    switch(tr("Sharper posters"), p.hdCovers, tr("Titles in My list take TMDB's or AniList's poster where it is surely the same title. Hold a poster to keep its source's own")) { it.copy(hdCovers = !it.hdCovers) }
                    switch(tr("Channels in circles"), p.liveRound, tr("Live TV's channels round rather than square, on Home and on its page")) { it.copy(liveRound = !it.liveRound) }
                    }
                    2 -> {
                    heading(tr("Letters"))
                    item { GroupName(tr("Font"), Modifier.padding(top = 4.dp).foundHere(tr("Font"), RoundedCornerShape(8.dp))) }
                    item { FontTiles(p.letters) { x -> store.setPrefs { it.copy(letters = x) } } }
                    aside(tr("Fancy letters are for Latin, Cyrillic and Vietnamese writing; other writing keeps this device's"))
                    choice(tr("Text size"), listOf(85, 100, 115, 130), p.textSize, { tr("{1}%", it) }, about = tr("Every word in the app, bigger or smaller")) { x -> store.setPrefs { it.copy(textSize = x) } }
                    choice(tr("Time format"), ClockWay.entries, p.app.clock, { it.label }, about = tr("Times of day everywhere in Streamlah: 9:05 PM or 21:05")) { x -> store.setPrefs { it.copy(app = it.app.copy(clock = x)) } }
                    heading(tr("Easier to see"))
                    switch(tr("High contrast"), p.contrast, tr("Quiet words and lines brighter, easier to read")) { it.copy(contrast = !it.contrast) }
                    if (store.platform.keys) switch(tr("Thicker focus ring"), p.thickRing, tr("The ring around what is chosen, twice as thick")) { it.copy(thickRing = !it.thickRing) }
                    choice(tr("Movement"), listOf(null) + Motion.entries, p.moves, { it?.label ?: tr("What suits this device") }, about = tr("Pages, panels and menus coming in, light under the finger, cards growing under the remote")) { x -> store.setPrefs { it.copy(moves = x) } }
                    switch(tr("Less see-through"), p.solid, tr("Glass and see-through bars made solid")) { it.copy(solid = !it.solid) }
                    if (tv || store.platform.mobile) switch(if (tv) tr("Sounds") else tr("Vibration"), p.feel, if (tv) tr("A click as the remote presses") else tr("A light buzz as you tap")) { it.copy(feel = !it.feel) }
                    heading(tr("Language"))
                    choice(tr("Language"), listOf(null) + appLanguages.keys, p.language, key = "language", label = { c -> c?.let { appLanguages[it] } ?: tr("As this device") }) { x -> store.setPrefs { it.copy(language = x) } }
                    switch(tr("Categories in this language"), p.sayLabels, tr("The rows, categories and filters of sources. Off is as they write them")) { it.copy(sayLabels = !it.sayLabels) }
                    }
                    else -> {
                    if (tv) {
                        heading(tr("Television"))
                        choice(tr("Screen edges"), listOf(0, 2, 3, 4, 5), p.edges, ::edgesWord, about = tr("For televisions that cut off the edges: the app is drawn this far in from each")) { x -> store.setPrefs { it.copy(edges = x) } }
                        switch(tr("Clock on Home"), p.tvClock, tr("The time in the top corner")) { it.copy(tvClock = !it.tvClock) }
                        choice(tr("Screensaver"), listOf(0, 5, 10, 15, 30), p.screensaver, ::minutesWord, about = tr("After this long with nothing pressed, posters from My list drift by with the time. Any button brings you back")) { x -> store.setPrefs { it.copy(screensaver = x) } }
                    }
                    if (store.platform.hasHomeRows) {
                        // Each TV's own: what its home screen shows of Streamlah (TvRows.kt).
                        heading(tr("The TV's home screen"))
                        val on = p.turning.tvRows
                        fun turned(row: TvRow) = { x: Prefs -> x.copy(turning = x.turning.copy(tvRows = x.turning.tvRows.let { if (row in it) it - row else it + row })) }
                        switch(tr("Keep watching"), TvRow.Watching in on, tr("What you're watching, in the TV's own row to go on with"), set = turned(TvRow.Watching))
                        switch(tr("Library"), TvRow.Library in on, tr("Films and shows you saved, in a row of their own"), set = turned(TvRow.Library))
                        switch(tr("New episodes"), TvRow.New in on, tr("Out in the last 7 days, of your shows. Looked for while Streamlah is open"), set = turned(TvRow.New))
                        switch(tr("For you"), TvRow.ForYou in on, if (store.forYouOn) tr("Suggested from what this profile watches") else tr("Empty while Suggest titles for me is off, in Home rows"), set = turned(TvRow.ForYou))
                        aside(tr("Anyone in the room sees these, so nothing of a private space, a locked profile or an NSFW extension is there. Some TVs ask before they add a row, and some show only Keep watching"))
                    }
                    heading(tr("This device"))
                    choice(tr("Graphics"), Graphics.entries, p.graphics, { it.label }, about = tr("Lighter leaves out fades, moving backgrounds and growing posters, as suits a TV or a slow box. Full brings them back.")) { x -> store.setPrefs { it.copy(graphics = x) } }
                    if (!store.platform.hasWindow && !tv) switch(tr("Hide the status bar"), p.hideBar, tr("The time, battery and signal at the top")) { it.copy(hideBar = !it.hideBar) }
                    if (store.platform.hasWindow) switch(tr("Full screen"), p.fullScreen) { it.copy(fullScreen = !it.fullScreen) }
                    if (store.platform.hasWindow) switch(tr("Always show scroll bars"), p.scrollBars, tr("Off, they show only while you scroll or the mouse is near")) { it.copy(scrollBars = !it.scrollBars) }
                    }
                    }
            }
            Part.HomeRows -> {
                    // Home's parts and this source's own rows in one list, dragged into the order wanted.
                    val src = store.current?.id
                    val theirs = store.friendLines()
                    // Whose rows these are: another source is put on Home here, and its rows come into the list.
                    val others = store.mediaSources
                    if (others.size > 1) item(contentType = SettingRow) { Pick(tr("Source"), false, value = store.current?.name ?: tr("None"), modifier = Modifier.padding(bottom = 8.dp)) {
                        nav.sheet = Sheet(tr("Source"), tr("Its rows are arranged here, and it is put on Home"), others.map { s -> s.name to { if (s.id != src) store.choose(s) } }, chosen = others.indexOfFirst { it.id == src })
                    } }
                    if (!Lite.on) switch(tr("Out today in the banner"), HomePart.Banner !in p.homeOff, tr("Its first slides, when something of yours is out today"), icon = Icons.sparkle, hue = Hue.amber) { x -> x.copy(homeOff = if (HomePart.Banner in x.homeOff) x.homeOff - HomePart.Banner else x.homeOff + HomePart.Banner) }
                    val fyOn = store.forYouOn
                    // Streamlah TV's Home has fewer: only those are here, and the others keep their places.
                    val every = p.homeLines(src, store.rows.map { it.name }, theirs); val listed = every.filter { (!Lite.on || onLiteHome(it)) && (Feature.Live.on || (it as? HomeLine.Part)?.part != HomePart.Live) }
                    item { HomeRowsList(nav, listed, { p.hidden(src, it, theirs) }, Modifier.focusRequester(first), off = { !fyOn && (it as? HomeLine.Part)?.part in FOR_YOU_PARTS }, save = { some -> val lines = if (listed.size < every.size) every.withOrder(some) else some; store.setPrefs { x -> if (src == null) x.copy(homeRows = (lines.mapNotNull { (it as? HomeLine.Part)?.part } + HomePart.entries).distinct()) else x.withLines(src, lines) } }) { l ->
                        store.setPrefs { x -> when (l) {
                            is HomeLine.Part -> x.copy(homeOff = if (l.part in x.homeOff) x.homeOff - l.part else x.homeOff + l.part)
                            is HomeLine.Mine -> x.copy(orders = x.orders.copy(homeMine = !x.orders.homeMine))
                            // Kept with friends' own settings, as their page sets them.
                            is HomeLine.Friend -> { scope.launch { store.friends.setMe { m -> m.copy(homeOn = if (l.row in m.homeOn) m.homeOn - l.row else m.homeOn + l.row) } }; x }
                            is HomeLine.Of -> if (src == null) x else x.rowsOff[src].orEmpty().let { now -> x.copy(rowsOff = x.rowsOff + (src to if (l.name in now) now - l.name else now + l.name), homeOff = x.homeOff - HomePart.Rows) }
                        } }
                    } }
                    aside(if (store.rows.isEmpty()) tr("This source's own rows come here once Home has them") else if (store.platform.keyed) tr("Press OK on one to move it. For {1}; another source has its own order", store.current?.name.orEmpty()) else tr("Drag by the handle, or hold one and drag it. For {1}; another source has its own order", store.current?.name.orEmpty()))
                    // For you: on or off, what it sees, what it was told, and starting over. Its rows are hidden in the list above.
                    heading(tr("For you"))
                    item(contentType = SettingRow) { Pick(tr("Suggest titles for me"), fyOn, value = if (fyOn) tr("On") else tr("Off"), note = if (fyOn) tr("Worked out on this device from what this profile watches. TMDB and AniList are asked what's like it") else tr("Off: nothing is suggested and TMDB and AniList aren't asked"), lead = tile(Icons.sparkle, Hue.amber)) { store.setForYou(!fyOn) } }
                    val taste = store.forYou.films.taste.ifEmpty { store.forYou.anime.taste }
                    if (!fyOn) aside(tr("What it learned is kept: turned on again, it starts where it left off"))
                    else if (taste.isNotEmpty()) aside(tr("What it sees in your taste: {1}", taste.take(6).joinToString(listComma()) { (g, share) -> tr(g) + " " + tr("{1}%", (share * 100).toInt().coerceAtLeast(1)) }))
                    if (fyOn) item(contentType = SettingRow) { val waits = rememberToRate(); Pick(tr("Rate what you watched"), false, value = if (waits.isEmpty()) null else counted(waits.size, "title"), note = tr("Like or dislike what you finished, one after another")) { nav.push(Screen.Rate()) } }
                    val likes = store.notInterested(like = true)
                    item(contentType = SettingRow) { Pick(tr("Titles you like"), false, value = counted(likes.size, "title"), note = tr("For you suggests more like these. Hold one to take it back")) {
                        nav.push(Screen.Listing(tr("Titles you like"), tr("For you suggests more like these"), Pager(store.scope, Page(likes, false)) { Page(emptyList(), false) }))
                    } }
                    val nots = store.notInterested()
                    item(contentType = SettingRow) { Pick(tr("Not interested"), false, value = counted(nots.size, "title"), note = tr("What you didn't like or don't want suggested. Hold one to take it back")) {
                        nav.push(Screen.Listing(tr("Not interested"), tr("For you won't suggest these"), Pager(store.scope, Page(nots, false)) { Page(emptyList(), false) }))
                    } }
                    item(contentType = SettingRow) { Pick(tr("Start over"), false, note = tr("Forgets what you said of its suggestions. What you watched stays"), opens = false) {
                        nav.sheet = Sheet(tr("Start over?"), tr("What you liked and what you didn't is forgotten on all your devices"), listOf(tr("Start over") to { store.forgetTaste() }, tr("Keep it") to {}))
                    } }
                    aside(tr("Worked out on this device from what this profile finished, saved, watched and liked, here and on its trackers, with TMDB's and AniList's suggestions"))
            }
            Part.TitlePage -> {
                    item { StatusCard(if (p.heroTrailers) tr("Trailers play at the top") else tr("Trailers are off"), if (!p.heroTrailers) tr("A title's page shows its picture, still") else if (p.trailerSound) tr("With sound, after {1}", if (p.trailerWait == 0) tr("Right away") else if (p.trailerWait == 1) tr("1 second") else tr("{1} seconds", p.trailerWait)) else tr("Without sound, after {1}", if (p.trailerWait == 0) tr("Right away") else if (p.trailerWait == 1) tr("1 second") else tr("{1} seconds", p.trailerWait)),
                        if (p.heroTrailers) Health.Good else Health.Off, Modifier.padding(bottom = 6.dp)) }
                    heading(tr("Poster beside the picture"))
                    // 0 never, 1 where the page has a wide picture and a logo to take its place, 2 always.
                    choice(tr("Hide the poster"), listOf(0, 1, 2), if (!p.hideSidePoster) 0 else if (p.posters.noPoster) 2 else 1, { when (it) { 0 -> tr("Never"); 1 -> tr("With a logo"); else -> tr("Always") } }, Modifier.focusRequester(first),
                        about = tr("With a logo hides it where a title's page has a wide picture and its logo. Always hides it on every page.")) { x -> store.setPrefs { it.copy(hideSidePoster = x > 0, posters = it.posters.copy(noPoster = x == 2)) } }
                    // Issue 45: off at first.
                    heading(tr("Title's name"))
                    switch(tr("Source's own name"), p.posters.siteNames, tr("Its name as the source writes it, with seasons, audio and quality, on posters and its page, rather than its tidied name or TMDB's logo")) { it.copy(posters = it.posters.copy(siteNames = !it.posters.siteNames)) }
                    heading(tr("Episodes"))
                    choice(tr("Episode layout"), EpisodeLayout.entries, p.posters.episodes, { it.label }, about = tr("Automatic is a list, or numbers where episodes have no pictures")) { x -> store.setPrefs { it.copy(posters = it.posters.copy(episodes = x)) } }
                    switch(tr("Season posters"), p.posters.seasons, tr("Off, a show's seasons are shown as text")) { it.copy(posters = it.posters.copy(seasons = !it.posters.seasons)) }
                    heading(tr("Trailers"))
                    switch(tr("Trailer in the picture"), p.heroTrailers, tr("A title's trailer plays in the picture at the top of its page, where one is found. Not on mobile data")) { it.copy(heroTrailers = !it.heroTrailers) }
                    if (p.heroTrailers) {
                        switch(tr("Start with sound"), p.trailerSound, tr("Its speaker button still turns the sound off")) { it.copy(trailer = it.trailer.copy(sound = !it.trailer.sound)) }
                        choice(tr("Wait before it starts"), TRAILER_WAITS, p.trailerWait, { if (it == 0) tr("Right away") else if (it == 1) tr("1 second") else tr("{1} seconds", it) },
                            about = tr("How long after the page opens the trailer begins")) { x -> store.setPrefs { it.copy(trailer = it.trailer.copy(wait = x)) } }
                    }
                    // Issue 37: dubbed into the sound language chosen in the player, where one is found.
                    val lang = store.trailerLanguage()
                    choice(tr("Trailer's language"), listOf(true, false), p.trailer.dubbed, { if (!it) tr("Original") else lang?.let { l -> tr("In {1}", tr(l)) } ?: tr("In your sound language") },
                        about = lang?.let { tr("In {1} where a trailer in it is found, else the original", tr(it)) }) { x -> store.setPrefs { it.copy(trailer = it.trailer.copy(dubbed = x)) } }
                    if (p.trailer.dubbed) switch(tr("A dubbed clip where there's no trailer"), p.trailer.clips, tr("A scene from YouTube in your sound language, to hear the dubbing. Not an official trailer")) { it.copy(trailer = it.trailer.copy(clips = !it.trailer.clips)) }
                    if (lang == null) aside(tr("Choose a sound language under Player first"))
            }
            Part.Tabs -> {
                    val mobile = store.platform.mobile; val phone = !wide && !store.platform.isTv && !store.platform.hasWindow
                    // Home in categories, or one Home of every source as before them (Music a tab of its own again): the two side by side.
                    heading(tr("Home layout"))
                    item { BigTiles(
                        BigTile(Icons.sparkle, tr("A Home for each kind"), tr("{1}: each with its own Home", mediaChoices().joinToString(listComma()) { it.label }), p.categories, null, Modifier.focusRequester(first).then(mark("split"))) { opened = "split"; if (!p.categories) store.setPrefs { it.copy(categories = true) } },
                        BigTile(Icons.home, tr("One Home for everything"), tr("One Home for every source; Music has a tab of its own"), !p.categories, null, mark("one")) { opened = "one"; if (p.categories) store.setPrefs { it.copy(categories = false) } },
                    ) }
                    // The categories on Home's button, as its Edit puts them away; one always stays.
                    if (p.categories) {
                        heading(tr("Kinds on Home's button"))
                        item { KindChips(p.mediaShown()) { m -> store.setPrefs { x ->
                            val on = m in x.mediaShown()
                            if (on && x.mediaShown().size == 1) x else x.copy(hiddenMedia = if (on) x.hiddenMedia + m else x.hiddenMedia - m, hiddenTabs = if (m == Media.Music && !on) x.hiddenTabs - Tab.Music else x.hiddenTabs)
                        } } }
                        aside(tr("At least one stays"))
                    }
                    heading(tr("Tabs"))
                    choice(tr("Start on"), p.tabs(mobile).filter { it != Tab.Settings }, p.start.takeIf { it in p.tabs(mobile) } ?: Tab.Home, { it.label }) { x -> store.setPrefs { it.copy(start = x) } }
                    // One switch a tab, by its own name; what always stays, said once below them.
                    for (t in Tab.entries.filter { it.optional(mobile) }) switch(t.label, t !in p.hiddenTabs) { it.copy(hiddenTabs = if (t in it.hiddenTabs) it.hiddenTabs - t else it.hiddenTabs + t) }
                    // Without categories, Music's tab: put away as its category is, so the two agree.
                    if (Feature.Browser.on) switch(Tab.Browser.label, p.browser.tab) { it.copy(browser = it.browser.copy(tab = !it.browser.tab)) }
                    if (!p.categories && Feature.Music.on) switch(Tab.Music.label, p.musicTab) { x -> if (x.musicTab) x.copy(hiddenMedia = x.hiddenMedia + Media.Music) else x.copy(hiddenMedia = x.hiddenMedia - Media.Music, hiddenTabs = x.hiddenTabs - Tab.Music) }
                    aside(if (mobile) tr("Home, Search, Library and Settings are always there") else tr("Home and Settings are always there. Hidden, the Library still opens from My list on Home and from your profile."))
                    // Explore's catalogs: each turned on or off, with two or more a switch between them there; and the person's own lists in them.
                    heading(tr("Catalogs in Explore"))
                    val catalogs = p.catalogsOn()
                    for (c in Catalog.entries.filter { it.usable }) switch(when (c) { Catalog.Nuvio -> tr("Nuvio collection"); Catalog.Addons -> tr("Add-on catalogs"); else -> c.label }, c in catalogs,
                        note = when (c) { Catalog.Nuvio, Catalog.Tmdb -> Tracker.Trakt.note; Catalog.Addons -> null; else -> c.tracker?.note }) { it.withCatalog(c, c !in it.catalogsOn()) }
                    aside(tr("With two or more on, a switch at the top of Explore goes between them. One always stays on."))
                    switch(tr("My lists in Explore"), p.explorer.mine, note = tr("What you plan to watch or read, from the trackers you're signed in to")) { it.copy(explorer = it.explorer.copy(mine = !it.explorer.mine)) }
                    if (phone) {
                        heading(tr("The bar"))
                        choice(tr("Style"), Dock.entries, p.dock, { it.label }, about = tr("Adaptive gets small while you scroll down and grows back when you scroll up.")) { x -> store.setPrefs { it.copy(dock = x) } }
                        // The bar's style alone doesn't make it glass (Telegram: Yooguyss chose Always expanded and looked for it). Not said where nothing is blurred.
                        if (glassBlurs && !store.light && !p.solid && p.room != Room.Glass && !p.glassy) aside(tr("For glass with the page blurred beneath it, turn on Liquid glass in Appearance, Theme."))
                        if (p.dock != Dock.Adaptive) switch(tr("Hide while scrolling"), p.dockHides) { it.copy(dockHides = !it.dockHides) }
                        // Islands: the source and the profile beside the tabs at Home's bottom; its tour once more, on Home.
                        if (p.dock == Dock.Islands) item(contentType = SettingRow) { Pick(tr("Show how Islands works"), false, note = tr("On Home, the source, the tabs and your profile are at the bottom"), icon = Icons.forward, modifier = mark("islands tour")) { opened = "islands tour"; nav.islandsTour++; nav.stack.clear(); nav.mediaOpen = false; nav.tab = Tab.Home } }
                    }
            }
            // As the reader's own panel sets them, for every title (a title's own way of reading is set in the reader).
            Part.Manga -> { mangaLook(store, nav, null, true, null, Modifier.focusRequester(first)); aside(tr("A title's own way of reading, from the right or as a long strip, is set in the reader")) }
            Part.Novels -> {
                    // A page as it will be read: its paper, letters, size, room between lines and tint, as each is chosen below.
                    item { PaperPreview(p, Modifier.padding(top = 6.dp, bottom = 4.dp)) }
                    // As the reader's own Text sets them: here for every novel at once. Sizes step left and right, as a remote does.
                    heading(tr("Text"))
                    item(contentType = SettingRow) { NumberDial(tr("Text size"), p.bookSize, BOOK_SIZES, 1, { "$it" }, modifier = Modifier.focusRequester(first), lead = tile(Icons.edit, Hue.amber)) { x -> store.setPrefs { it.copy(bookSize = x) } } }
                    item(contentType = SettingRow) { Dial(tr("Line spacing"), listOf(1.3f, 1.5f, 1.7f, 1.9f, 2.1f, 2.4f), p.bookLines, { MangaParts.number((it * 10 + .5f).toInt() / 10.0) }, lead = tile(Icons.fill, Hue.blue)) { x -> store.setPrefs { it.copy(bookLines = x) } } }
                    bookGap(store, tile(Icons.lines, Hue.teal)!!)
                    // Paper and letters as what they look like: "Aa" in each.
                    item(contentType = SettingRow) { PictureTiles(tr("Paper"), Paper.entries, p.paper, { it.label }, lead = tile(Icons.paper, Hue.amber), height = 48.dp, picture = { x, _ -> LettersPicture(Color(x.ground), Color(x.ink), bookFamily(p.bookLetters)) }) { x -> store.setPrefs { it.copy(paper = x) } } }
                    bookLetters(store) { icon, hue -> tile(icon, hue)!! }
                    if (wide) item(contentType = SettingRow) { Dial(tr("Column width"), listOf(480, 560, 680, 800, 960, 1200), p.bookWide, { "$it" }, lead = tile(Icons.full, Hue.slate)) { x -> store.setPrefs { it.copy(bookWide = x) } } }
                    bookMargins(store, wide) { icon, hue -> tile(icon, hue)!! }
                    item(contentType = SettingRow) { Swatches(tr("Tint"), PageTint.entries, p.bookTint, { it.label }, { if (it == PageTint.None) null else Color(it.colour) }, note = tr("A colour over the pages, as a night light"), lead = tile(Icons.sparkle, Hue.amber)) { x -> store.setPrefs { it.copy(bookTint = x) } } }
                    if (p.bookTint != PageTint.None) item(contentType = SettingRow) { NumberDial(tr("Tint strength"), p.bookTintStrength, 10..80, 10) { v -> store.setPrefs { it.copy(bookTintStrength = v) } } }
                    heading(tr("While reading"))
                    // Scrolled down, or a page at a time turned as a book's (two side by side in a wide window, as manga's).
                    item(contentType = SettingRow) { Pick(tr("How chapters are read"), p.bookPages, value = if (p.bookPages) tr("Page by page") else tr("Scrolling"), lead = tile(Icons.book, Hue.violet)) { store.setPrefs { it.copy(bookPages = !it.bookPages) } } }
                    if (p.bookPages) pageTurn(store, p.ambience.turn, PageTurn.None) { x -> store.setPrefs { it.copy(ambience = it.ambience.copy(turn = x)) } }
                    if (p.bookPages && wide) item(contentType = SettingRow) { Pick(tr("Two pages side by side"), p.twoPages, value = if (p.twoPages) tr("On") else tr("Off"), note = tr("In a wide window, as a book lies open"), lead = tile(Icons.book, Hue.violet)) { store.setPrefs { it.copy(twoPages = !it.twoPages) } } }
                    item(contentType = SettingRow) { NumberDial(tr("Speed of scrolling by itself"), p.bookSpeed, 1..10, 1, { "$it" }, lead = tile(Icons.speed, Hue.red)) { v -> store.setPrefs { it.copy(bookSpeed = v) } } }
                    switch(tr("Keep the screen on"), p.bookAwake, icon = Icons.sparkle, hue = Hue.teal) { it.copy(bookAwake = !it.bookAwake) }
                    switch(tr("Time and battery"), p.ambience.clock.on, tr("At the bottom while the bars are hidden"), icon = Icons.clock, hue = Hue.slate) { it.copy(ambience = it.ambience.copy(clock = it.ambience.clock.copy(on = !it.ambience.clock.on))) }
                    if (p.ambience.clock.on && !p.bookPages) switch(tr("See-through background"), p.ambience.clock.clear, tr("The time and battery lie over the page, outlined, rather than in a strip under it"), icon = Icons.fill, hue = Hue.slate) { it.copy(ambience = it.ambience.copy(clock = it.ambience.clock.copy(clear = !it.ambience.clock.clear))) }
                    item(contentType = SettingRow) { PictureTiles(tr("Tap zones"), TapZones.entries, p.bookTapZones, { it.label }, note = tr("Where a tap goes back or on; in the middle it shows the bars"), lead = tile(Icons.turn, Hue.blue), height = 56.dp, picture = { x, on -> TapZonesPicture(x, on) }) { x -> store.setPrefs { it.copy(bookTapZones = x) } } }
                    if (store.platform.volumeKeys) {
                        switch(tr("Volume keys turn pages"), p.bookVolumeKeys, tr("Down for the next page"), icon = Icons.sound, hue = Hue.amber) { it.copy(bookVolumeKeys = !it.bookVolumeKeys) }
                        if (p.bookVolumeKeys) switch(tr("The other way round"), p.bookVolumeInverted, tr("Up for the next page"), icon = Icons.turn, hue = Hue.amber) { it.copy(bookVolumeInverted = !it.bookVolumeInverted) }
                    }
                    aside(tr("Scrolling by itself is turned on in the reader, under Reader settings"))
                    heading(tr("Read aloud"))
                    val voice = store.voice
                    if (voice == null) aside(tr("This device has no voice to read with"))
                    else {
                        // Asked first: what is read goes to Microsoft.
                        if (voice.canGoOnline) item(contentType = SettingRow) { Pick(tr("Online voices"), p.onlineVoices, value = if (p.onlineVoices) tr("On") else tr("Off"), note = tr("Natural voices in every language, a woman's and a man's, from Microsoft"), modifier = mark("online"), lead = tile(Icons.cloud, Hue.blue)) {
                            opened = "online"
                            if (p.onlineVoices) store.setPrefs { it.copy(onlineVoices = false) }
                            else nav.sheet = Sheet(tr("Use online voices?"), tr("What is read aloud is sent to Microsoft, which turns it into speech, as Edge's Read aloud does. It needs a connection; without one, this device's own voice reads."),
                                listOf(tr("Leave it off") to {}, tr("Turn on") to { store.setPrefs { it.copy(onlineVoices = true) } }))
                        } }
                        val rates = listOf(.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
                        choice(tr("Speed"), rates, p.bookRate, ::speedLabel, icon = Icons.speed, hue = Hue.red) { x -> store.setPrefs { it.copy(bookRate = x) } }
                        // A voice for each language novels are read in here: the app's, and those of the novel sources added.
                        item(contentType = SettingRow) {
                            val all by produceState(emptyList<VoiceChoice>(), voice, store.prefs.onlineVoices) { value = runCatching { voice.voices() }.getOrDefault(emptyList()) }
                            val langs = (listOf(store.platform.language) + store.homeSources.filter { it.novel }.mapNotNull { it.lang })
                                .map { it.substringBefore('-').lowercase() }.distinct().filter { l -> voicesFor(all, l, store.platform.language).isNotEmpty() }
                            Column {
                                for (l in langs) {
                                    val mine = voicesFor(all, l, store.platform.language)
                                    val chosen = voiceFor(all, p.bookVoices[l], l, store.platform.language)
                                    val label = mine.firstOrNull { it.id == chosen }?.let(::voiceLabel) ?: tr("The system's")
                                    Pick(tr("Voice") + "  ·  " + languageName(l), false, value = label, modifier = mark("voice $l"), lead = tile(Icons.mic, Hue.violet)) {
                                        opened = "voice $l"
                                        chooseVoice(store, nav, voice, l, all, reading = false) {}
                                    }
                                }
                            }
                        }
                        aside(tr("A voice chosen is heard at once, and kept for every novel in its language."), top = 10.dp)
                    }
                    ambienceLines(store, heard = true, name = true)
            }
            Part.Downloads -> {
                    val places = store.platform.places()
                    val here = places.firstOrNull { it.path == p.downloadPlace } ?: store.platform.homePlace()?.let { h -> places.firstOrNull { it.path == h.path } } ?: places.firstOrNull()
                    // How many are kept and how much room they take, beside what is left: pressed, what is downloaded.
                    item {
                        val done = store.downloads.all.filter { it.state == Saved2.Done }
                        val free = remember(here?.path, done.size) { here?.let { store.platform.freeBytes(it.path) } ?: -1L }
                        StorageCard(done.distinctBy { it.title.key }.size, done.sumOf { it.bytes }, free, here?.label?.takeIf { places.size > 1 }, Modifier.focusRequester(first)) { nav.toDownloads() }
                    }
                    // Another place chosen: those kept elsewhere offered to go there too (the list, and what plays them, following).
                    fun keepIn(x: KeepPlace) {
                        val was = here?.path; store.platform.mayKeep(x); store.setPrefs { it.copy(downloadPlace = x.path) }
                        val there = store.downloads.elsewhere(x.path).takeIf { x.path != was && store.downloads.moving == null }.orEmpty()
                        val titles = there.distinctBy { it.title.key }.size
                        // Downloads already in it (another Streamlah's, or from before it was installed again) come into the list.
                        if (titles == 0) store.downloads.findMine(quiet = true)
                        else nav.sheet = Sheet(tr("Move your downloads there too?"), counted(titles, "title") + "  ·  " + sizeText(there.sumOf { it.bytes.coerceAtLeast(0) }) + "\n" + tr("Those on their way are paused while they move, then go on there."),
                            listOf(tr("Move them") to { store.downloads.moveTo(x) }, tr("Leave them where they are") to { store.downloads.findMine(quiet = true) }))
                    }
                    // A computer: its folders (Downloads, Videos or Movies), one of the person's own, and where it is, to be opened.
                    // Android: what it asks for said first (All files access, or leave to write to storage), then its folder picker; a card's folders too.
                    fun pick() = store.platform.pickFolder { x -> if (x != null) keepIn(x) else store.notice = if (!store.platform.folderAccess) tr("Without that leave, a folder can't be chosen") else tr("The folder can't be written to") }
                    fun other() { if (store.platform.folderAccess) pick() else nav.sheet = Sheet(tr("Choose another folder"), tr("To keep downloads in a folder of your own, a card's too, Android asks once that Streamlah may reach your files. Allow it, then come back."), listOf(tr("Go on") to { pick(); Unit }, tr("Not now") to {})) }
                    val keep = if (store.platform.canPickFolder) tr("Keep them in") else tr("Keep them on")
                    if (here != null && (places.size > 1 || store.platform.choosesFolder)) heading(tr("Where they go"))
                    if (here != null && (places.size > 1 || store.platform.choosesFolder)) item(contentType = SettingRow) {
                        Pick(keep, false, value = here.label, modifier = mark("place")) {
                            opened = "place"
                            nav.sheet = Sheet(keep, tr("For those begun from now on."), places.map { x -> (x.label + "  ·  " + sizeText(store.platform.freeBytes(x.path))) to { keepIn(x) } } + listOfNotNull(if (store.platform.choosesFolder) tr("Choose another folder") to { other(); Unit } else null), places.indexOf(here).coerceAtLeast(0))
                        }
                    }
                    store.downloads.moving?.let { m -> item(contentType = SettingRow) {
                        Pick(tr("Moving downloads"), false, value = tr("Stop"), note = tr("{1} of {2}", minOf(m.done + 1, m.titles), m.titles) + "  ·  " + "${(m.part * 100).toInt()}%", modifier = mark("moving")) { opened = "moving"; store.downloads.stopMoving() }
                    } }
                    if (here != null && store.platform.canPickFolder) item(contentType = SettingRow) { Pick(tr("Open the folder"), false, note = here.path, icon = Icons.forward, modifier = mark("open place")) { opened = "open place"; store.platform.showFolder(here.path) } }
                    heading(tr("How they download"))
                    switch(tr("Only over Wi-Fi"), p.downloadWifi, tr("Not over mobile data, or a connection that counts it")) { it.copy(downloadWifi = !it.downloadWifi) }
                    choice(tr("Size"), listOf(0, 1080, 720, 480), p.downloadSize, ::sizeName, about = tr("What is chosen to begin with. It is asked each time.")) { x -> store.setPrefs { it.copy(downloadSize = x) } }
                    choice(tr("At once"), listOf(1, 2, 3, 4), p.downloadsAtOnce, { "$it" }) { x -> store.setPrefs { it.copy(downloadsAtOnce = x) }; store.downloads.pump() }
                    choice(tr("Connections per download"), (listOf(0, 4, 8, 16, 32) + p.downloadParts).distinct().sorted(), p.downloadParts, { if (it == 0) tr("Auto") else "$it" }, about = tr("Each file is split into parts that download at the same time. Auto uses {1} ({2} on low-memory devices). A site that refuses parts gets one connection.", downloadParts(0, false), downloadParts(0, true))) { x -> store.setPrefs { it.copy(downloadParts = x) } }
                    switch(tr("Remove what is watched"), p.downloadsGo, tr("As the next episode begins, or at its end")) { it.copy(downloadsGo = !it.downloadsGo) }
                    choice(tr("Keep the next ones ready"), listOf(0, 1, 2, 3, 5), p.downloadsAhead, { if (it == 0) tr("Off") else "$it" }, about = tr("As an episode you downloaded is watched, this many after it download too")) { x -> store.setPrefs { it.copy(downloadsAhead = x) } }
                    heading(tr("Manga and novels"))
                    choice(tr("Save manga as"), listOf(false, true), p.turning.mangaFolders, { if (it) tr("Pictures in a folder") else tr("CBZ") }, about = tr("CBZ is one file for each chapter, which other comic apps open. For chapters downloaded from now on.")) { x -> store.setPrefs { it.copy(turning = it.turning.copy(mangaFolders = x)) } }
                    choice(tr("Save novels as"), listOf(false, true), p.turning.novelPages, { if (it) tr("Web pages") else tr("EPUB") }, about = tr("One book of all your chapters, for any e-book app")) { x -> store.setPrefs { it.copy(turning = it.turning.copy(novelPages = x)) } }
                    val old = store.downloads.oldWay; val changing = store.downloads.changing
                    if (old.isNotEmpty() || changing != null) item(contentType = SettingRow) {
                        Pick(tr("Change the ones you have"), false, value = if (changing != null) tr("{1} of {2}", changing.first, changing.second) else tr("Change"), note = if (changing != null) tr("Making files of your chapters") else tr("Saved the old way: {1}", counted(old.size, "chapter")), modifier = mark("change old")) {
                            if (changing == null) { opened = "change old"; nav.sheet = Sheet(tr("Change the ones you have?"), counted(old.size, "chapter") + "\n" + tr("They become CBZ and EPUB files. Nothing is downloaded again, and the old files go once each new one is whole."),
                                listOf(tr("Change them") to { store.downloads.changeOld() }, tr("Leave them as they are") to {})) }
                        }
                    }
                    choice(tr("Download new chapters"), NewDownloads.entries, p.downloadNew, { it.label }, about = tr("As the library's update finds them. Of titles you're reading: one with a chapter read.")) { x -> store.setPrefs { it.copy(downloadNew = x) } }
                    switch(tr("Translate chapters as they download"), p.turning.readDownloads, tr("Of manga and novels: into the language and with the translator their reader uses, where it translates them. Read so with no connection.")) { it.copy(turning = it.turning.copy(readDownloads = !it.turning.readDownloads)) }
                    heading(tr("While they download"))
                    switch(tr("Downloading bar"), p.downloadsBar, tr("What is downloading, over the pages. Downloads in Library still show it.")) { it.copy(downloadsBar = !it.downloadsBar) }
                    switch(tr("Say when one is done"), p.downloadsSay, tr("A moment at the foot of the screen")) { it.copy(downloadsSay = !it.downloadsSay) }
                    // Music's: songs from the person's other devices, the Browser's audio files, and the lists kept downloaded (each profile's own, synced).
                    val mc = store.music.saved.choices
                    heading(tr("Music"))
                    item(contentType = SettingRow) { Pick(tr("Songs from your other devices"), mc.fromOthers, value = if (mc.fromOthers) tr("On") else tr("Off"), note = tr("A song downloaded in the Browser on another of your devices downloads here too, from where it came"), modifier = mark("from others")) { opened = "from others"; store.music.choose { it.copy(fromOthers = !it.fromOthers) } } }
                    item(contentType = SettingRow) { Pick(tr("Browser downloads in Music"), mc.fromBrowser, value = if (mc.fromBrowser) tr("On") else tr("Off"), note = tr("An audio file downloaded in the Browser is a song in Music, in its Browser playlist"), modifier = mark("from browser")) { opened = "from browser"; store.music.choose { it.copy(fromBrowser = !it.fromBrowser) } } }
                    // The songs that were on this device: this device's own choices.
                    if (store.ownSongs.files != null) {
                        item(contentType = SettingRow) { LaunchedEffect(Unit) { store.ownSongs.ready() }; AddsSongsItself(mark("own songs")) }
                        item(contentType = SettingRow) { Pick(tr("Folders to look in"), false, note = tr("Find my music: what was added, and what wasn't"), modifier = mark("song folders")) { opened = "song folders"; nav.push(Screen.FoundMusic()) } }
                        if (store.ownSongs.kept.removed.isNotEmpty()) item(contentType = SettingRow) { Pick(tr("Songs you removed"), false, value = "${store.ownSongs.kept.removed.size}", modifier = mark("songs removed")) { opened = "songs removed"; nav.push(Screen.FoundMusic(REMOVED_SONGS)) } }
                    }
                    val keptDown = store.music.saved.keptDown.mapNotNull { id -> (if (id == LIKED) tr("Liked songs") else store.music.saved.lists.firstOrNull { it.id == id }?.name)?.let { id to it } }
                    if (keptDown.isNotEmpty()) heading(tr("Kept downloaded"))
                    for ((id, name) in keptDown) item(contentType = SettingRow) { Pick(name, true, value = tr("Stop"), note = tr("A song put in it later downloads too"), modifier = mark("kept $id")) { opened = "kept $id"; store.music.keepDownloaded(id, false) } }
            }
            Part.Services -> {
                    val keys = store.saved.keys
                    fun card(x: SubtitlePlace, note: String = x.note, lead: Boolean = false): ServiceCard {
                        val own = x.key(keys).isNotEmpty()
                        val (state, word) = when {
                            own -> KeyState.Own to (if (x == SubtitlePlace.Tmdb || x == SubtitlePlace.IntroDb) tr("Your key") else tr("On"))
                            x == SubtitlePlace.Tmdb && TrackerIds.tmdb.isNotEmpty() -> KeyState.Given to tr("Built in")
                            x == SubtitlePlace.IntroDb -> KeyState.Given to tr("Streamlah's key")
                            else -> KeyState.Missing to (if (x == SubtitlePlace.Tmdb) tr("Needs a key") else tr("Add key"))
                        }
                        return ServiceCard(x.label, x.hue, note, state, word, (if (lead) Modifier.focusRequester(first) else Modifier).then(mark(x.label))) { opened = x.label; place = x }
                    }
                    item {
                        val with = SubtitlePlace.entries.filter { it.key(keys).isNotEmpty() }
                        StatusCard(
                            if (with.isEmpty()) tr("No keys of your own yet") else tr("{1} of {2} have a key of yours", with.size, SubtitlePlace.entries.size),
                            if (with.isEmpty()) tr("Subtitles are found online without one; a key adds more places") else with.joinToString(listComma()) { it.label },
                            if (with.isEmpty()) Health.Off else Health.Good, Modifier.padding(bottom = 6.dp),
                        )
                    }
                    heading(tr("Subtitles"))
                    item { ServiceCards(listOf(ServiceCard(tr("Find online"), Color(0xFF5A5F6B), tr("By title, season and episode. Needs no key"), KeyState.Given, tr("Always on"), mark("online")) { opened = "online"; nav.sheet = Sheet(tr("Find online"), tr("Subtitles are looked for by title, season and episode, with no key. It is always on."), listOf(tr("Done") to {})) }) +
                        SubtitlePlace.entries.filter { it != SubtitlePlace.Tmdb && it != SubtitlePlace.IntroDb && it.debrid == null }.mapIndexed { i, x -> card(x, lead = i == 0) }) }
                    aside(tr("More places to look, with a key of your own. Keys stay on your devices."), top = 6.dp)
                    heading(tr("Torrents"))
                    if (store.platform.torrents) item(contentType = SettingRow) { Pick(tr("Play with peers"), p.torrents, value = if (p.torrents) tr("On") else tr("Off"), note = peersNote(store.platform.torrentPack, p.torrents), modifier = mark("peers")) {
                        opened = "peers"
                        if (p.torrents) store.setPrefs { it.copy(torrents = false) }
                        else nav.sheet = Sheet(tr("Play torrents with peers?"), tr("While a torrent plays, this device downloads it from other people and shares the parts it has with them, and they see its address. Where that is against the law or your network's rules, leave it off."), listOf(tr("Leave it off") to {}, tr("Turn on") to { store.setPrefs { it.copy(torrents = true) } }))
                    } }
                    else aside(tr("This device plays torrents only through a debrid service"))
                    aside(tr("A debrid service, with a key of your own, plays the torrents it holds at once, without peers."), top = 6.dp, bottom = 6.dp)
                    // How long each one's paid time has left, asked once a page.
                    item {
                        SubtitlePlace.entries.forEach { x -> x.debrid?.let { d -> val k = x.key(keys); if (k.isNotEmpty()) LaunchedEffect(d, k) { store.torrents.until(d, k) } } }
                        ServiceCards(SubtitlePlace.entries.filter { it.debrid != null }.map { x ->
                            val end = x.debrid?.takeIf { x.key(keys).isNotEmpty() }?.let { store.torrents.ends[it] }
                            val days = end?.let { ((it - store.platform.now()) / 86_400_000L).toInt() }
                            card(x, note = when { days == null -> x.note; days < 0 -> tr("Its paid time is over"); days == 0 -> tr("Paid time ends today"); days == 1 -> tr("Paid for 1 more day"); else -> tr("Paid for {1} more days", days) })
                        })
                    }
                    heading(tr("Explore and skip times"))
                    item { ServiceCards(listOf(card(SubtitlePlace.Tmdb, tr("For Explore. A key of your own takes the place of the one built in")), card(SubtitlePlace.IntroDb))) }
                    // What translates manga pages, novels and subtitles: Google, free, or the person's own AI.
                    heading(tr("Translation"))
                    item {
                        val ready = keys.aiAddress.isNotBlank() && keys.aiModel.isNotBlank()
                        val mine = ready && p.translator == "ai"
                        // A model on this device: shown where one can run here (an engine, and memory for one); its own page.
                        val m = store.models
                        val local = m.inUse
                        val onDevice = if (store.platform.deviceAi == null) null else ServiceCard(tr("On this device"), Color(0xFF5FE3B5),
                            if (local != null) local.label + "  ·  " + sizeText(local.bytes) + "  ·  " + tr("Works offline, nothing is sent") else tr("A Qwen model translates here, offline. Downloaded once"),
                            if (local != null) KeyState.Own else KeyState.Missing,
                            if (local != null && p.translator == DEVICE) tr("In use") else if (local != null) tr("Use it") else tr("Get a model"), mark("device")) {
                            opened = "device"; if (local != null && p.translator != DEVICE) m.use(local) else nav.push(Screen.Setting(Part.Models))
                        }
                        ServiceCards(listOfNotNull(
                            ServiceCard(tr("Google Translate"), Color(0xFF4285F4), tr("Free, without an account"), KeyState.Given, if (mine || p.translator == DEVICE) tr("Free") else tr("In use"), mark("google")) {
                                opened = "google"; store.setPrefs { it.copy(translator = "") }
                            },
                            onDevice,
                            ServiceCard(tr("Your own AI"), Color(0xFF7C5CFF), if (ready) (AiKind.of(keys.aiAddress)?.takeIf { it != AiKind.Other }?.label ?: keys.aiAddress.removePrefix("http://").removePrefix("https://").substringBefore('/')) + "  ·  " + keys.aiModel else tr("Ollama, LM Studio, DeepSeek, OpenRouter or OpenAI. With your key, or none on your own computer"),
                                if (ready) KeyState.Own else KeyState.Missing, if (mine) tr("In use") else if (ready) tr("Use it") else tr("Add"), mark("ai")) {
                                opened = "ai"; if (ready && !mine) store.setPrefs { it.copy(translator = "ai") } else aiOpen = true
                            },
                        ))
                    }
                    aside(tr("Manga pages, novels and subtitles are translated by the one in use. Keys stay on your devices."), top = 6.dp)
                    if (ownAiOf(p, keys) != null) item(contentType = SettingRow) {
                        val style = AiStyle.of(p.aiStyle)
                        Pick(tr("Translation style"), false, value = style.label, note = style.note) { chooseStyle(store, nav) }
                    }
                    // The person's own words to their AI besides the style's: kept as typed, a moment after the last key.
                    if (ownAiOf(p, keys) != null) {
                        item {
                            val told = remember { TextFieldState(p.aiPrompt) }
                            LaunchedEffect(told) {
                                snapshotFlow { told.text.toString() }.collectLatest { t ->
                                    delay(600); val v = t.take(AI_PROMPT_MOST); if (v != store.prefs.aiPrompt) store.setPrefs { it.copy(aiPrompt = v) }
                                }
                            }
                            Field(told, tr("Your own instructions"), Modifier.fillMaxWidth().padding(top = 8.dp), ImeAction.Done, ground = Ink.well, onClear = { told.clearText() }) {
                                store.setPrefs { it.copy(aiPrompt = told.text.toString().take(AI_PROMPT_MOST)) }
                            }
                        }
                        aside(tr("Told to your own AI besides the style, in your own words: names to keep, honorifics, how a character speaks."), top = 6.dp)
                    }
            }
            Part.Browser -> {
                    heading(tr("Search engine"))
                    choice(tr("Search with"), Engine.entries.map { it.id } + "own", if (p.browser.engine == "own") "own" else p.engine.id, { id -> Engine.entries.firstOrNull { it.id == id }?.shown ?: tr("Your own") }, Modifier.focusRequester(first)) { x -> store.setPrefs { it.copy(browser = it.browser.copy(engine = x)) } }
                    if (p.browser.engine == "own") item {
                        val url = remember { TextFieldState(p.browser.own) }; var wrong by remember { mutableStateOf<String?>(null) }
                        AddressLine(url, "https://…?q=%s", wrong, p.ownEngine && url.text.toString().trim() == p.browser.own.trim()) {
                            val t = url.text.toString().trim()
                            wrong = if ("%s" !in t || websiteAddress(t.replace("%s", "x")) == null) tr("Its address, with %s where the words go") else { store.setPrefs { it.copy(browser = it.browser.copy(own = t)) }; store.notice = tr("Saved"); null }
                        }
                    }
                    switch(tr("Suggestions while typing"), p.browser.suggest, note = tr("What you type goes to the search engine as you type it")) { it.copy(browser = it.browser.copy(suggest = !it.browser.suggest)) }
                    heading(tr("Bookmarks"))
                    switch(tr("Bookmarks bar"), p.browser.marksBar, note = tr("Under the address, on a computer. {1} shows or hides it", if (store.platform.deviceName.startsWith("Mac")) "⌘⇧B" else "Ctrl+Shift+B")) { it.copy(browser = it.browser.copy(marksBar = !it.browser.marksBar)) }
                    heading(tr("Downloads"))
                    switch(tr("Offer videos found"), p.browser.offerVideos, note = tr("A card to play or download a video a page plays. Off: the download key shows it")) { it.copy(browser = it.browser.copy(offerVideos = !it.browser.offerVideos)) }
                    heading(tr("Translate"))
                    item(contentType = SettingRow) { Pick(tr("Translate pages into"), false, value = languageOfTranslation(store), note = tr("Translate this page, in the Browser's ⋮ menu"), modifier = mark("Translate pages into")) { chooseBrowserTarget(store, nav) } }
                    switch(tr("Offer to translate pages"), p.browser.offerTranslate, note = tr("A card when a page isn't in the language you translate into")) { it.copy(browser = it.browser.copy(offerTranslate = !it.browser.offerTranslate)) }
                    item(contentType = SettingRow) { Pick(tr("Translate on their own"), false, value = p.browser.autoTranslate.label, note = if (p.browser.autoTranslate == AutoTranslate.Every) tr("Every page not in {1} is translated as it opens", languageOfTranslation(store)) else null, modifier = mark("Translate on their own")) { chooseAutoTranslate(store, nav) } }
                    item(contentType = SettingRow) { Pick(tr("Always translated"), false, value = p.browser.alwaysTranslate.joinToString(", ") { languageSaid(it) }.ifEmpty { tr("None") }, modifier = mark("Always translated")) { editLanguages(store, nav, tr("Always translated"), { it.alwaysTranslate }) { b, l -> b.copy(alwaysTranslate = l, autoTranslate = if (l.isNotEmpty() && b.autoTranslate == AutoTranslate.Never) AutoTranslate.Chosen else b.autoTranslate) } } }
                    item(contentType = SettingRow) { Pick(tr("Never offered"), false, value = p.browser.neverOffer.joinToString(", ") { languageSaid(it) }.ifEmpty { tr("None") }, modifier = mark("Never offered")) { editLanguages(store, nav, tr("Never offered"), { it.neverOffer }) { b, l -> b.copy(neverOffer = l) } } }
                    item(contentType = SettingRow) { Pick(tr("Never offered on these sites"), false, value = p.browser.neverOfferSites.size.toString(), modifier = mark("Never offered on these sites")) { editSites(store, nav) } }
                    heading(tr("Navigation bar"))
                    switch(Tab.Browser.label, p.browser.tab, note = tr("Its tab, to open any site at any time")) { it.copy(browser = it.browser.copy(tab = !it.browser.tab)) }
                    heading(tr("Opened lately"))
                    item(contentType = SettingRow) { Pick(tr("Clear the pages opened lately"), false, value = p.browser.recent.size.toString(), modifier = mark("Clear the pages opened lately")) { store.setPrefs { it.copy(browser = it.browser.copy(recent = emptyList())) }; store.notice = tr("Cleared") } }
                    item(contentType = SettingRow) { Pick(tr("Sites with ads let through"), false, value = p.browser.adsAllowed.size.toString(), modifier = mark("Sites with ads let through")) { editAdSites(store, nav) } }
                    aside(tr("Ads and trackers are blocked on every site, with EasyList and EasyPrivacy. Pages opened in a private space aren't kept"), top = 4.dp)
                    heading(tr("For developers"))
                    val d = store.platform.deviceName
                    switch(tr("Let pages be inspected"), p.browser.inspect, note = when {
                        d.startsWith("Mac") -> tr("⌘⌥I or ⋮ › Inspect opens Safari's Web Inspector for the page, on this device only")
                        d.startsWith("Linux") -> tr("F12 or ⋮ › Inspect opens the page's inspector, on this device only")
                        d.startsWith("Windows") -> tr("F12 or ⋮ › Inspect opens Chrome's DevTools for the page, on this device only")
                        d.startsWith("iP") -> tr("Safari's Develop menu on a Mac sees the pages, with the device on a cable; on this device only")
                        else -> tr("Chrome's chrome://inspect on a computer sees the pages, with the device on a cable; on this device only")
                    }) { it.copy(browser = it.browser.copy(inspect = !it.browser.inspect)) }
            }
            Part.Network -> {
                    if (store.platform.hasDns) {
                        item { DnsCard(p.dns, p.dnsUrl, dnsTimes) { dnsRound++ } }
                        heading(tr("Secure DNS"))
                        item { DnsTiles(p.dns, p.dnsUrl, dnsTimes, first) { x -> store.setPrefs { it.copy(dns = x) } } }
                        if (p.dns == Resolver.Custom) item {
                            val url = remember { TextFieldState(p.dnsUrl) }; var wrong by remember { mutableStateOf<String?>(null) }
                            AddressLine(url, "https://…/dns-query", wrong, Resolver.Custom.address(p.dnsUrl).isNotEmpty() && url.text.toString().trim() == p.dnsUrl.trim()) { wrong = save(url) }
                        }
                        aside(tr("Looks addresses up over https, where a network blocks sites by name. Whoever you choose sees the names of the sites you reach."), top = 4.dp)
                    }
                    if (store.platform.hasProxy) {
                        heading(tr("Proxy"))
                        item { ProxyCard(p.proxy, if (store.platform.hasDns) null else first) { useProxy(it) } }
                        aside(tr("What the app fetches and plays goes through it. This device and your home network are reached without it."), top = 4.dp)
                    }
                    heading(tr("Where GitHub is blocked"))
                    item(contentType = SettingRow) { Pick(tr("GitHub mirror"), p.mirror, value = if (p.mirror) tr("On") else tr("Off"), note = tr("Lists and extensions by way of jsDelivr, where GitHub is blocked. They can be half a day behind"), modifier = if (store.platform.hasDns || store.platform.hasProxy) Modifier else Modifier.focusRequester(first)) { store.setPrefs { it.copy(mirror = !it.mirror) } } }
            }
            Part.Features -> {
                    // What is off is this device's own ([Features]); the two choices on top, then each part by itself.
                    val all = Features.here(); val off = Features.off.intersect(all.toSet())
                    item { BigTiles(
                        BigTile(Icons.grid, tr("Everything"), tr("All parts of the app"), off.isEmpty(), null, Modifier.focusRequester(first)) { store.setFeatures(emptySet()) },
                        BigTile(Icons.play, tr("Just streaming"), tr("Films, shows, anime and Live TV"), off == Features.beside(), null, Modifier) { store.setFeatures(Features.beside()) },
                    ) }
                    fun part(f: Feature) { if (f in all) item(contentType = SettingRow) { Pick(f.label, f.on, value = if (f.on) tr("On") else tr("Off"), note = f.about, lead = tile(f.icon, if (f.on) f.hue else Hue.slate)) {
                        store.setFeatures(if (f.on) Features.off + f else Features.off - f) } } }
                    heading(tr("Watch and listen"))
                    part(Feature.Live); part(Feature.Music); part(Feature.Audiobooks)
                    if (!Lite.on) {
                        heading(tr("Readers"))
                        part(Feature.Manga); part(Feature.Novels)
                        heading(tr("Web"))
                        part(Feature.Browser)
                    }
                    aside(tr("Only on this device. Nothing is deleted: extensions, lists and downloads are there again when a part is turned back on."))
            }
            Part.Advanced -> {
                    item { StatusCard(tr("Streamlah {1}", APP_VERSION), tr("If something goes wrong, the logs say what happened. A reset can't be undone"), Health.Good, Modifier.padding(bottom = 6.dp)) }
                    heading(tr("Finding faults"))
                    item(contentType = SettingRow) { Pick(tr("Logs"), false, note = tr("What the app has said lately, for finding faults"), modifier = Modifier.focusRequester(first), icon = Icons.paper) { nav.openSetting(Part.Logs) } }
                    heading(tr("Space"))
                    item(contentType = SettingRow) {
                        var bytes by remember { mutableLongStateOf(-1L) }
                        LaunchedEffect(Unit) { bytes = store.cacheBytes() }
                        Pick(tr("Clear cache"), false, value = if (bytes < 1_048_576) null else "${bytes / 1_048_576} MB", note = tr("Posters, manga pages, Home's rows and streamed video kept on this device. They load again when needed"), noteLines = 5, modifier = mark("pictures"), icon = Icons.bin) {
                            opened = "pictures"; scope.launch { store.clearCache(); bytes = store.cacheBytes(); store.notice = tr("Cache cleared") }
                        }
                    }
                    heading(tr("Reset"))
                    item(contentType = SettingRow) { Pick(tr("Reset, and keep extensions"), false, note = tr("History, My list and settings go"), modifier = mark("reset")) {
                        opened = "reset"; nav.sheet = Sheet(tr("Reset?"), tr("History, My list and every setting go. Extensions and add-ons stay."), listOf(tr("Keep it") to {}, tr("Reset") to { store.reset(true); Unit }))
                    } }
                    item(contentType = SettingRow) { Pick(tr("Reset everything"), false, note = tr("As on the first day"), modifier = mark("all")) {
                        opened = "all"; nav.sheet = Sheet(tr("Reset everything?"), tr("Extensions and add-ons go too."), listOf(tr("Keep it") to {}, tr("Reset everything") to { store.reset(false); Unit }))
                    } }
            }
            Part.Logs -> {
                    val all = lines.orEmpty()
                    val faults = all.count(::logFault)
                    item {
                        val keys: @Composable () -> Unit = {
                            Button(tr("Look again"), modifier = Modifier.focusRequester(first)) { looks++ }
                            // Into a file, to send with a report of what went wrong.
                            if (all.isNotEmpty()) Button(tr("Save the log"), look = Look.Primary, modifier = mark("savelog")) {
                                scope.launch {
                                    val text = store.platform.logText()
                                    if (!store.platform.saveFile("Streamlah-log-${store.platform.todayAt()}.txt", text) { store.notice = tr("Log saved") }) store.notice = tr("This device has nothing to choose a file with")
                                }
                            }
                            if (all.isNotEmpty() && !store.platform.isTv) Button(tr("Copy")) { store.notice = if (store.platform.copy(all.joinToString("\n"))) tr("Copied") else tr("It couldn't be copied") }
                        }
                        val wide = LocalWide.current
                        Column(Modifier.padding(bottom = if (wide) 6.dp else 12.dp), Arrangement.spacedBy(10.dp)) {
                            StatusCard(if (lines == null) tr("One moment") else counted(all.size, "line"), if (faults == 0) tr("Nothing went wrong lately") else tr("{1} of them say something went wrong", faults),
                                if (faults == 0) Health.Good else Health.Wrong, action = if (wide) ({ Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { keys() } }) else null)
                            // On a phone they take the card's whole width, over its words: beneath it there.
                            if (!wide) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { keys() }
                        }
                    }
                    if (all.isNotEmpty()) item {
                        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Field(logFind, tr("Find in the logs"), Modifier.weight(1f), icon = Icons.search, onClear = { logFind.clearText() }) {}
                            Chip(tr("Only faults"), onlyFaults) { onlyFaults = !onlyFaults }
                        }
                    }
                    val q = logFind.text.toString().trim()
                    val shown = all.asReversed().filter { (!onlyFaults || logFault(it)) && (q.isEmpty() || it.contains(q, true)) }
                    if (lines != null && shown.isEmpty()) item { Txt(if (all.isEmpty()) tr("Nothing yet.") else tr("No line says that"), type.body, Modifier.padding(start = 6.dp, top = 6.dp)) }
                    // The newest first; each can be focused, so a remote can move through them. Faults in red.
                    items(shown.size) { i -> val l = shown[i]; Box(Modifier.fillMaxWidth().pressable(8.dp) {}.padding(vertical = 2.dp)) { Txt(l, type.small.copy(color = if (logFault(l)) Ink.chili else type.small.color), maxLines = 4) } }
            }
            Part.Space -> {
                    // Inside the space: its own settings. Outside, only what it is: the same for everyone, whether they have one or not.
                    val sp = store.space
                    // Outside, where its owner chose to show its line here (the logo tapped 7 times): a way in from here too.
                    if (sp == null && store.prefs.spaceLine) item(contentType = SettingRow) { Pick(tr("Open private space"), false, note = tr("Type its password, or choose one to make it"), icon = Icons.forward, modifier = Modifier.focusRequester(first), lead = tile(Icons.lock, Hue.violet)) { nav.spaceAsk = false } }
                    // Its password forgotten: what is in it can't be had, but it can be taken away.
                    if (sp == null && store.prefs.spaceLine) item(contentType = SettingRow) { Pick(tr("Forgot its password?"), false, note = tr("Remove this profile's private spaces, and all that is in them"), modifier = mark("forgot"), lead = tile(Icons.key, Hue.red)) {
                        opened = "forgot"
                        nav.sheet = Sheet(tr("Remove this profile's private spaces?"), tr("Everything in them is lost, here and on your other devices. What was downloaded in them stays where it is."),
                            listOf(tr("Keep it") to {}, tr("Remove it") to { scope.launch { store.forgetSpaces(); store.notice = tr("Private spaces removed") } }))
                    } }
                    if (sp != null) {
                        // Open: what it is, when it locks, and the lock itself, at the top.
                        item { SpaceCard(if (sp.lockAfter == 0) tr("It locks as soon as you leave the app") else tr("It locks {1} minutes after you leave the app", sp.lockAfter),
                            if (store.platform.hasWindow) tr("Or tap the lock on Home, or press {1}, from anywhere", spaceKeys(store.platform)) else tr("Or tap the lock on Home"), Modifier.focusRequester(first)) { leaveSpace(store, nav) } }
                        // What is its own here, whatever it is outside.
                        heading(tr("Only in this space"))
                        choice(tr("Speed videos start at"), (startSpeeds + sp.own.speed).distinct().sorted(), sp.own.speed, { if (it == 1f) tr("Normal") else speedLabel(it) }, about = tr("For every video in this space, whatever the speed outside. One chosen in the player is kept too."), icon = Icons.speed, hue = Hue.blue) { store.setSpace(own = sp.own.copy(speed = it)) }
                        if (store.platform.hasDns) {
                            choice(tr("Secure DNS"), listOf<Resolver?>(null) + Resolver.entries, sp.own.dns, { when (it) { null -> tr("Same as outside"); Resolver.Off -> tr("Off"); else -> it.label } },
                                about = tr("The whole app uses it while this space is open. It hides the names of the sites you reach from your network, but isn't a VPN."), icon = Icons.globe, hue = Hue.green) { r ->
                                store.setSpace(own = sp.own.copy(dns = r, dnsUrl = sp.own.dnsUrl.ifEmpty { p.dnsUrl })) }
                            if (sp.own.dns == Resolver.Custom) item {
                                val url = remember { TextFieldState(sp.own.dnsUrl) }; var wrong by remember { mutableStateOf<String?>(null) }
                                AddressLine(url, "https://…/dns-query", wrong, Resolver.Custom.address(sp.own.dnsUrl).isNotEmpty() && url.text.toString().trim() == sp.own.dnsUrl.trim()) {
                                    val u = url.text.toString().trim()
                                    wrong = if (Resolver.Custom.address(u).isEmpty()) tr("That isn't an https address") else { store.space?.let { store.setSpace(own = it.own.copy(dnsUrl = u)) }; store.notice = tr("Saved"); null }
                                }
                            }
                        }
                        aside(tr("Kept sealed in this space. When it locks, your usual settings are back."))
                        heading(tr("Locking"))
                        choice(tr("How it opens"), SpaceWay.entries, sp.file.way, { it.label }, icon = Icons.unlock, hue = Hue.violet) { store.setSpace(way = it) }
                        // This device's only: what syncs stays sealed with the password.
                        val pinned = sp.file.id in store.spacePinIds
                        item(contentType = SettingRow) { Pick(tr("PIN on this device"), pinned, value = if (pinned) tr("On") else tr("Off"), note = tr("Four digits open it here, with Use PIN. After {1} wrong ones, its password is asked for", SPACE_PIN_TRIES), modifier = mark("spacepin"), lead = tile(Icons.grid, Hue.green)) {
                            opened = "spacepin"
                            if (!pinned) spacePin = true
                            else nav.sheet = menuOf(tr("PIN on this device"), null, listOf(Doing(tr("Change PIN"), Icons.edit) { spacePin = true }, Doing(tr("Remove PIN"), Icons.bin, danger = true) { scope.launch { store.setSpacePin(null); store.notice = tr("PIN removed") } }), art = signArt(Icons.grid, Hue.green))
                        } }
                        // The phone's strong finger or face, this phone's alone as its PIN is: the space's key kept behind it.
                        store.biometric?.strong?.let { kind -> val faced = store.spaceByFace
                            item(contentType = SettingRow) { Pick(kind.unlock, faced, value = if (faced) tr("On") else tr("Off"), note = tr("On this phone only: never synced or backed up"), modifier = mark("spaceface"), lead = tile(kind.icon, Hue.green)) {
                                opened = "spaceface"; scope.launch { store.setSpaceBiometric(!faced) }
                            } }
                        }
                        choice(tr("Lock when I leave the app"), listOf(0, 5, 15, 30), sp.lockAfter, { if (it == 0) tr("At once") else tr("After {1} minutes", it) }, icon = Icons.clock, hue = Hue.blue) { store.setSpace(lockAfter = it) }
                        item(contentType = SettingRow) { Pick(tr("Lock when the screen locks"), sp.own.lockWithScreen, value = if (sp.own.lockWithScreen) tr("On") else tr("Off"), note = tr("At once, however long is chosen above"), modifier = mark("lockscreen"), lead = tile(Icons.lock, Hue.violet)) { store.setSpace(own = sp.own.copy(lockWithScreen = !sp.own.lockWithScreen)) } }
                        item(contentType = SettingRow) { Pick(tr("Pause when I leave the app"), sp.pauseAway, value = if (sp.pauseAway) tr("On") else tr("Off"), note = if (store.platform.hasWindow) tr("A video or music pauses when another window is chosen, or the app is put away") else tr("A video or music pauses when the app is put away"), modifier = mark("pauseaway"), lead = tile(Icons.pause, Hue.amber)) { store.setSpace(pauseAway = !sp.pauseAway) } }
                        heading(tr("What's in it"))
                        val mine = store.outsideExtensions
                        if (mine.isNotEmpty()) item(contentType = SettingRow) { Pick(tr("Move extensions in"), false, value = "${mine.size}", note = tr("From your profile into this space: they're taken out of the profile"), modifier = mark("movein"), lead = tile(Icons.puzzle, Hue.green)) {
                            opened = "movein"
                            val nsfw = mine.filter { it.info.forAdults }
                            nav.sheet = Sheet(tr("Move extensions in"), null,
                                (if (nsfw.size > 1) listOf(tr("All NSFW ({1})", nsfw.size) to { store.moveIn(nsfw) }) else emptyList()) + mine.map { i -> i.info.name to { store.moveIn(listOf(i)) } },
                                leads = { n -> (if (nsfw.size > 1) n - 1 else n).let { k -> if (k < 0) SheetLead("", icon = Icons.selectAll) else mine.getOrNull(k)?.let { SheetLead(it.info.name, it.info.iconUrl?.replace("%size%", "128")) } } })
                        } }
                        item(contentType = SettingRow) { var n by remember { mutableStateOf<Int?>(null) }
                            LaunchedEffect(sp.outside) { n = store.nsfwOutside().size }
                            Pick(tr("Move NSFW titles in"), false, value = n?.toString(), note = tr("From your library into this space: they're taken out of the library"), modifier = mark("titlesin"), lead = tile(Icons.library, Hue.green)) {
                                opened = "titlesin"
                                if (n == 0) store.notice = tr("No NSFW titles in your library") else scope.launch { store.bringNsfwIn() }
                            } }
                        item(contentType = SettingRow) { Pick(tr("Choose titles to move in"), false, note = tr("Any titles, a whole kind or a collection"), modifier = mark("choosein"), lead = tile(Icons.selectAll, Hue.violet)) { opened = "choosein"; nav.bringingIn = true } }
                        item(contentType = SettingRow) { Pick(tr("Move them in by themselves"), sp.own.bringNsfw, value = if (sp.own.bringNsfw) tr("On") else tr("Off"), note = tr("Each time this space opens, NSFW titles saved outside it are moved in"), modifier = mark("bringin"), lead = tile(Icons.refresh, Hue.green)) {
                            opened = "bringin"; val on = !sp.own.bringNsfw
                            store.setSpace(own = sp.own.copy(bringNsfw = on)); if (on) scope.launch { store.bringNsfwIn() } } }
                        item(contentType = SettingRow) { var others by remember { mutableStateOf<List<Title>?>(null) }
                            LaunchedEffect(sp.outside, store.saved.library, store.saved.collections, store.saved.repos) { others = store.othersInside() }
                            Pick(tr("Move other titles out"), false, value = others?.size?.toString(), note = tr("Titles here that aren't NSFW, back to your library"), modifier = mark("titlesout"), lead = tile(Icons.library, Hue.blue)) {
                                opened = "titlesout"; val these = others.orEmpty()
                                if (these.isEmpty()) store.notice = tr("Every title here is NSFW")
                                else nav.sheet = Sheet(tr("Move {1} titles out of this space?", these.size), tr("They show in your library again, here and on your other devices."),
                                    listOf(tr("Keep them") to {}, tr("Move them out") to { store.bringOut(these) }))
                            } }
                        item(contentType = SettingRow) { Pick(tr("Change the password"), false, modifier = mark("respace"), lead = tile(Icons.key, Hue.slate)) { opened = "respace"; nav.spaceAsk = true } }
                        item { Spacer(Modifier.height(10.dp)) }
                        item(contentType = SettingRow) { DangerLine(tr("Remove this private space"), mark("unspace")) {
                            opened = "unspace"
                            nav.sheet = Sheet(tr("Remove this private space?"), tr("Its extensions, lists, history and downloads go, here and on your other devices."), listOf(tr("Keep it") to {}, tr("Remove it") to { scope.launch { store.removeSpace(); nav.pop() } }))
                        } }
                    }
                    heading(tr("How it works"))
                    told(Icons.people, Hue.violet, tr("Each profile can have a private space that nobody else can see: its own extensions, Keep watching, lists and searches. NSFW extensions, and Hentai in Explore, are shown only there."))
                    told(Icons.unlock, Hue.blue, tr("To open it, hold the source's name at the top of Home for 3 seconds, then type its password. The first time, the password you choose makes it."))
                    told(Icons.lock, Hue.amber, tr("It locks when you leave the app, and is sealed with its password. A forgotten password can't be got back, and what was in the space is lost."))
                    told(Icons.grid, Hue.green, tr("Inside it, you can choose a PIN for this device. It stays on this device only, and opens the space with Use PIN. The password still seals what syncs and is backed up."))
                    told(Icons.cloud, Hue.green, tr("Nothing outside it shows that it's there: not on Discord, to friends or to trackers. It syncs, and goes in every backup, sealed with its password."))
                    told(Icons.download, Hue.slate, tr("What is downloaded inside it is listed only there. Its files are kept as any download is, where you keep downloads, so they can be copied and played elsewhere."))
            }
            Part.Licences -> {
                    item { Field(licenceFind, tr("Search {1} licences", licences.size), Modifier.fillMaxWidth().padding(bottom = 10.dp).focusRequester(first), icon = Icons.search, onClear = { licenceFind.clearText() }) {} }
                    val q = licenceFind.text.toString().trim()
                    val shown = if (q.isEmpty()) licences else licences.filter { (name, l) -> name.contains(q, true) || l.contains(q, true) }
                    if (shown.isEmpty()) aside(tr("None by that name"))
                    items(shown.size, key = { shown[it].first }, contentType = { SettingRow }) { i -> val (name, l) = shown[i]; Pick(name, false, value = l.takeIf { it.length <= 16 }, note = l.takeIf { it.length > 16 }) {} }
            }
        }
    } } }
        place?.let { ServicePanel(it) { place = null; nav.closedSheet++ } }
        if (spacePin) PinPad(tr("Choose a 4-digit PIN"), null, { true }, { pin -> spacePin = false; nav.closedSheet++; scope.launch { store.setSpacePin(pin); store.notice = tr("PIN set") } }, { spacePin = false; nav.closedSheet++ }, lead = { SettingIcon(Icons.lock, Hue.violet, 60.dp) })
        if (aiOpen) AiPanel(nav) { aiOpen = false; nav.closedSheet++ }
    }
}

enum class SubtitlePlace(val label: String, val id: String, val more: String, val page: String) {
    OpenSubtitles("OpenSubtitles", "os", "The largest. A name and password raise how many a day", "https://www.opensubtitles.com/en/consumers"),
    SubDL("SubDL", "subdl", "Films and series", "https://subdl.com/panel/api"),
    SubSource("SubSource", "subsource", "Films and series", "https://subsource.net/api-docs"),
    Tmdb("TMDB", "tmdb", "Films and shows in Explore, and some Nuvio scrapers. An API key is free", "https://www.themoviedb.org/settings/api"),
    RealDebrid("Real-Debrid", "rd", "Torrents it holds play at once, as plain links", "https://real-debrid.com/apitoken"),
    AllDebrid("AllDebrid", "ad", "Torrents it holds play at once, as plain links", "https://alldebrid.com/apikeys"),
    TorBox("TorBox", "torbox", "Torrents it holds play at once, as plain links", "https://torbox.app/settings"),
    IntroDb("IntroDB", "introdb", "Skip times you send go in your name. Without a key they go as Streamlah's", "https://introdb.app/account");
    // StreamLah comes with a TMDB key: said so, as people read "an API key is free" as one being needed (Nuvio's scrapers have it too).
    val note get() = if (this == Tmdb && TrackerIds.tmdb.isNotEmpty()) tr("Films and shows in Explore, and Nuvio's scrapers. One comes built in: your own is needed only should it stop working") else tr(more)
    val debrid get() = Debrid.entries.firstOrNull { it.id == id }
    fun key(k: Keys) = when (this) { OpenSubtitles -> k.osKey; SubDL -> k.subdl; SubSource -> k.subsource; Tmdb -> k.tmdb; RealDebrid -> k.rd; AllDebrid -> k.ad; TorBox -> k.torbox; IntroDb -> k.introDb }
}

/** One service: its key, whether it works, and where a key comes from. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BoxScope.ServicePanel(x: SubtitlePlace, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current || store.platform.isTv
    val k = store.saved.keys
    val fields = remember { if (x == SubtitlePlace.OpenSubtitles) listOf(TextFieldState(k.osKey), TextFieldState(k.osName), TextFieldState(k.osPassword)) else listOf(TextFieldState(x.key(k))) }
    val hints = listOf(tr("Key"), tr("Name (not needed)"), tr("Password (not needed)"))
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    if (!store.platform.hasTouch) LaunchedEffect(Unit) { first.take() }
    store.platform.BackHandler(true, onClose)
    fun put(v: List<String>) = store.setKeys { when (x) { SubtitlePlace.OpenSubtitles -> it.copy(osKey = v[0], osName = v[1], osPassword = v[2]); SubtitlePlace.SubDL -> it.copy(subdl = v[0]); SubtitlePlace.SubSource -> it.copy(subsource = v[0]); SubtitlePlace.Tmdb -> it.copy(tmdb = v[0]); SubtitlePlace.RealDebrid -> it.copy(rd = v[0]); SubtitlePlace.AllDebrid -> it.copy(ad = v[0]); SubtitlePlace.TorBox -> it.copy(torbox = v[0]); SubtitlePlace.IntroDb -> it.copy(introDb = v[0]) } }
    fun save() {
        val v = fields.map { it.text.toString().trim() }
        if (v[0].isEmpty()) { said = false to tr("It needs a key"); return }
        put(v)
        if (!busy) scope.launch { busy = true; said = null; try { val wrong = x.debrid.let { d -> if (d != null) store.torrents.check(d, v[0]) else store.services.check(x.id) }; said = if (wrong == null) true to tr("{1} works", x.label) else false to wrong } finally { busy = false } }
    }
    val page = x.page.removePrefix("https://").removePrefix("www.").substringBefore('/')
    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xB3000000)).clickable(null, null) { onClose() }.focusProperties { canFocus = false })
    Column(Modifier.align(Alignment.Center).imePadding().padding(16.dp).widthIn(max = if (wide) 720.dp else 560.dp).panelled(RoundedCornerShape(28.dp)).border(1.dp, Ink.line, RoundedCornerShape(28.dp)).clickable(null, null) {}.focusProperties { canFocus = false }) {
        Row(Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp), Arrangement.spacedBy(24.dp), Alignment.Top) {
            Column(Modifier.weight(1f).then(if (store.platform.hasTouch) Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()) else Modifier).focusProperties { canFocus = true }.keepsFocus(), Arrangement.spacedBy(12.dp)) {
                // Its mark, its name and what it is for.
                Row(Modifier.padding(bottom = 4.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    LetterLogo(x.label, x.hue, 46.dp)
                    Column(Modifier.weight(1f)) { Txt(x.label, type.title, maxLines = 1); Txt(x.note, settingNote(type), Modifier.padding(top = 3.dp), 3) }
                }
                fields.forEachIndexed { i, t -> Field(t, hints[i], (if (i == 0) Modifier.focusRequester(first) else Modifier).fillMaxWidth(), ImeAction.Done, hidden = i == 2, ground = Ink.well) { save() } }
                // How the check went, only once there is something to say.
                if (busy) Row(Modifier.padding(start = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Box(Modifier.size(7.dp).background(androidx.compose.ui.graphics.Color(0xFFFFB14A), androidx.compose.foundation.shape.CircleShape)); Txt(tr("Checking"), settingNote(type), maxLines = 1) }
                else said?.let { s -> Said(s.second, s.first) }
                // Where a key comes from: a line of its own, not a word floating under the field.
                if (!wide) Row(Modifier.fillMaxWidth().pressable(16.dp) { store.platform.openPage(x.page) }.background(Ink.well, RoundedCornerShape(16.dp)).border(1.dp, Ink.line, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).background(Ink.line, RoundedCornerShape(10.dp)), Alignment.Center) { Icon(Icons.key, 16.dp, Ink.pandan) }
                    Column(Modifier.weight(1f)) { Txt(tr("Get a key"), settingName(type), maxLines = 1); Txt(page, settingNote(type), maxLines = 1) }
                    Icon(Icons.forward, 16.dp, Ink.mute)
                }
            }
            if (wide) Column(Modifier.width(184.dp).background(Ink.well, RoundedCornerShape(20.dp)).border(1.dp, Ink.line, RoundedCornerShape(20.dp)).padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                // Where pages open here (not a television), the code and the address open it too.
                val opens = !store.platform.isTv
                val open = if (opens) Modifier.pointerHoverIcon(PointerIcon.Hand).clickable { store.platform.openPage(x.page) } else Modifier
                QrPicture(x.page, 156.dp, open)
                Txt(tr("Get a key with your phone"), type.label.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), maxLines = 2)
                Txt(page, type.small.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center).let { if (opens) it.copy(color = Ink.pandan, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline) else it }, Modifier.focusProperties { canFocus = false }.then(open), 2)
            }
        }
        // Its buttons along the bottom, under a line: what is done most at the end.
        Row(Modifier.fillMaxWidth().padding(top = 20.dp).parted(true, 0.dp).padding(horizontal = 24.dp, vertical = 16.dp).focusProperties { canFocus = true }.keepsFocus(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (x.key(k).isNotEmpty()) Button(tr("Take it out"), look = Look.Quiet) { put(listOf("", "", "")); fields.forEach { f -> f.edit { replace(0, length, "") } }; said = null; first.requestFocus() }
            Spacer(Modifier.weight(1f))
            Button(tr("Close"), look = Look.Quiet, onClick = onClose)
            Button(if (busy) tr("Checking") else tr("Save and check"), look = Look.Primary) { save() }
        }
    }
}

/**
 * The person's own AI, as anyone sets it up: which one (a row of them, each saying what it costs), its key pasted (none for one on
 * their own computer), a model picked from those it has. Saved and checked, it translates from then on.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BoxScope.AiPanel(nav: Nav, onClose: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current || store.platform.isTv
    val k = store.saved.keys
    var kind by remember { mutableStateOf(AiKind.of(k.aiAddress)) }
    val address = remember { TextFieldState(k.aiAddress) }
    val key = remember { TextFieldState(k.aiKey) }
    val model = remember { TextFieldState(k.aiModel) }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var busy by remember { mutableStateOf(false) }
    var listing by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    if (!store.platform.hasTouch) LaunchedEffect(Unit) { first.take() }
    store.platform.BackHandler(true, onClose)
    fun choose(x: AiKind) {
        if (x == kind) return
        kind = x; said = null
        address.setTextAndPlaceCursorAtEnd(x.address)
        model.setTextAndPlaceCursorAtEnd(x.models.firstOrNull().orEmpty())
        key.clearText()
    }
    fun where(x: AiKind) = if (x.local || x == AiKind.Other) address.text.toString().trim() else x.address
    // Its models as it lists them, those to start with first; on one's own computer, only those it has.
    fun pickModel() {
        val x = kind ?: return
        if (listing) return
        scope.launch {
            listing = true; said = null
            val got = try { aiModels(store.platform, where(x), key.text.toString()) } finally { listing = false }
            val all = (x.models.filter { got == null || !x.local || it in got } + got.orEmpty()).distinct()
            if (all.isEmpty()) { said = false to (if (got == null) tr("It didn't answer") else if (x == AiKind.Ollama) tr("None downloaded yet. In Terminal: ollama pull qwen3:8b") else tr("It has no models yet")); return@launch }
            nav.sheet = Sheet(tr("Model"), if (got == null) tr("It didn't list its models: these are the usual ones") else null,
                all.take(80).map { m -> m to { model.setTextAndPlaceCursorAtEnd(m) } }, all.indexOf(model.text.toString().trim()))
        }
    }
    fun save() {
        val x = kind ?: run { said = false to tr("Pick one first"); return }
        val a = where(x); val m = model.text.toString().trim(); val s = key.text.toString().trim()
        if (a.isEmpty()) { said = false to tr("It needs an address and a model"); return }
        if (s.isEmpty() && !x.local && x != AiKind.Other) { said = false to tr("Paste its key"); return }
        if (m.isEmpty()) { said = false to tr("Pick a model"); return }
        store.setKeys { it.copy(aiAddress = a, aiModel = m, aiKey = s) }
        if (!busy) scope.launch {
            busy = true; said = null
            try {
                val wrong = aiCheck(store.platform, OwnAi(a, m, s))
                said = if (wrong == null) true to tr("{1} translates", m) else false to wrong
                if (wrong == null) store.setPrefs { it.copy(translator = "ai") }
            } finally { busy = false }
        }
    }
    val x = kind
    val page = x?.page?.takeIf { !x.local || !store.platform.isTv }
    val pageName = page?.removePrefix("https://")?.removePrefix("www.")?.substringBefore('/')
    Box(Modifier.fillMaxSize().dimsPage().clickable(null, null) { onClose() }.focusProperties { canFocus = false })
    Column(Modifier.align(Alignment.Center).imePadding().padding(16.dp).widthIn(max = if (wide) 760.dp else 560.dp).panelled(RoundedCornerShape(28.dp)).border(1.dp, Ink.line, RoundedCornerShape(28.dp)).clickable(null, null) {}.focusProperties { canFocus = false }) {
        Row(Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp), Arrangement.spacedBy(24.dp), Alignment.Top) {
            Column(Modifier.weight(1f).then(if (store.platform.hasTouch) Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()) else Modifier).focusProperties { canFocus = true }.keepsFocus(), Arrangement.spacedBy(12.dp)) {
                Row(Modifier.padding(bottom = 4.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(46.dp).background(Color(0xFF7C5CFF), RoundedCornerShape(14.dp)), Alignment.Center) { Icon(Icons.sparkle, 22.dp, Color.White) }
                    Column(Modifier.weight(1f)) {
                        Txt(tr("Your own AI"), type.title, maxLines = 1)
                        Txt(tr("Pick one, paste its key, and it's ready"), settingNote(type), Modifier.padding(top = 3.dp), 2)
                    }
                }
                // Which one: each a chip; the one chosen says what it costs, and what it needs.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiKind.entries.forEach { a -> Chip(a.shown, a == x, if (a == (x ?: AiKind.entries.first())) Modifier.focusRequester(first) else Modifier) { choose(a) } }
                }
                if (x != null) {
                    Txt(x.note, settingNote(type), Modifier.padding(start = 4.dp), 3)
                    if (x.local || x == AiKind.Other) Field(address, tr("Address"), Modifier.fillMaxWidth(), ImeAction.Next, ground = Ink.well) { save() }
                    if (x.local) Txt(tr("From a phone or TV: your computer's address on your network, like {1}", "http://192.168.1.5:" + x.address.substringAfterLast(':')), settingNote(type), Modifier.padding(start = 4.dp), 2)
                    if (!x.local) Field(key, if (x == AiKind.Other) tr("Key (none on your own computer)") else tr("Key"), Modifier.fillMaxWidth(), ImeAction.Done, hidden = true, ground = Ink.well) { save() }
                    if (x == AiKind.Other) Field(model, tr("Model"), Modifier.fillMaxWidth(), ImeAction.Done, ground = Ink.well) { save() }
                    else Pick(tr("Model"), false, value = if (listing) tr("Checking") else model.text.toString().ifEmpty { tr("Pick a model") }) { pickModel() }
                    if (busy) Row(Modifier.padding(start = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Box(Modifier.size(7.dp).background(Color(0xFFFFB14A), androidx.compose.foundation.shape.CircleShape)); Txt(tr("Checking"), settingNote(type), maxLines = 1) }
                    else said?.let { s -> Said(s.second, s.first) }
                    // Where a key (or the app itself) comes from: a line of its own on a phone; a code beside, where there is room.
                    if (page != null && (!wide || x.local)) Row(Modifier.fillMaxWidth().pressable(16.dp) { store.platform.openPage(page) }.background(Ink.well, RoundedCornerShape(16.dp)).border(1.dp, Ink.line, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Box(Modifier.size(32.dp).background(Ink.line, RoundedCornerShape(10.dp)), Alignment.Center) { Icon(if (x.local) Icons.download else Icons.key, 16.dp, Ink.pandan) }
                        Column(Modifier.weight(1f)) { Txt(if (x.local) tr("Get {1}", x.label) else tr("Get a key"), settingName(type), maxLines = 1); Txt(pageName.orEmpty(), settingNote(type), maxLines = 1) }
                        Icon(Icons.forward, 16.dp, Ink.mute)
                    }
                } else said?.let { s -> Said(s.second, s.first) }
            }
            if (page != null && wide && x != null && !x.local) Column(Modifier.width(184.dp).background(Ink.well, RoundedCornerShape(20.dp)).border(1.dp, Ink.line, RoundedCornerShape(20.dp)).padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                val opens = !store.platform.isTv
                val open = if (opens) Modifier.pointerHoverIcon(PointerIcon.Hand).clickable { store.platform.openPage(page) } else Modifier
                QrPicture(page, 156.dp, open)
                Txt(if (x.local) tr("Get {1}", x.label) else tr("Get a key with your phone"), type.label.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), maxLines = 2)
                Txt(pageName.orEmpty(), type.small.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center).let { if (opens) it.copy(color = Ink.pandan, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline) else it }, Modifier.focusProperties { canFocus = false }.then(open), 2)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 20.dp).parted(true, 0.dp).padding(horizontal = 24.dp, vertical = 16.dp).focusProperties { canFocus = true }.keepsFocus(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (k.aiAddress.isNotEmpty() || k.aiModel.isNotEmpty()) Button(tr("Take it out"), look = Look.Quiet) {
                store.setKeys { it.copy(aiAddress = "", aiModel = "", aiKey = "") }; store.setPrefs { it.copy(translator = "") }
                kind = null; listOf(address, key, model).forEach { it.clearText() }; said = null; first.requestFocus()
            }
            Spacer(Modifier.weight(1f))
            Button(tr("Close"), look = Look.Quiet, onClick = onClose)
            Button(if (busy) tr("Checking") else tr("Save and check"), look = Look.Primary) { save() }
        }
    }
}

/**
 * The page beside Settings' list waits till the focus has stayed on a line a moment: pressed quickly up or down the list (a remote),
 * each page was built as its line was passed, and on a TV's slow processor the frames fell seconds behind the key presses.
 */
private class PaneWait(private val wait: Long) {
    private var job: Job? = null
    private var pending: (() -> Unit)? = null
    fun later(scope: kotlinx.coroutines.CoroutineScope, show: () -> Unit) {
        job?.cancel(); pending = show
        job = scope.launch { delay(wait); pending = null; show() }
    }
    /** What waits, at once: right or OK goes into the page of the line in focus. */
    fun now() { job?.cancel(); pending?.invoke(); pending = null }
    fun drop() { job?.cancel(); pending = null }
}

private const val SETTLE_MS = 250L
/** With light graphics (a TV's weak chip): a page took 0.3 to 0.6 s to build on a projector, Installed 2 s, so at 250 ms one was
 * built between nearly every two presses of a remote walking the list, and the presses waited behind it; at 700 ms still between
 * presses a second apart. Built once the remote rests. */
private const val LIGHT_SETTLE_MS = 1200L

/** Under Play with peers: what plays them, and where the app doesn't carry it, that it is downloaded, how far, or that it waits for a connection. */
private fun peersNote(pack: FetchedPart?, on: Boolean): String = when {
    pack == null || pack.here -> tr("Through a torrent server on this device")
    pack.progress != null -> tr("Getting the torrent engine… {1}%", ((pack.progress ?: 0f) * 100).toInt())
    on -> tr("The torrent engine downloads once there is a connection")
    else -> tr("The torrent engine downloads once this is on, about {1} MB", pack.megabytes)
}
