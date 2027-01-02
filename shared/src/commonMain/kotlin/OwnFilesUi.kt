package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/*
 * The pages of what is the person's own on this device: their books in Library (Your books), and the music found here
 * (Find my music: what was added, what wasn't and why, where to look).
 */

/** The person's own books, as a shelf of the Library's ([Nav.shelf]). */
const val BOOKS_SHELF = "own books"
/** The songs on this device, as a list of the person's own; and those of another ("device:" and which). */
const val ON_DEVICE = "on device"
const val OF_DEVICE = "device:"

/** Books chosen from this device's files and added; [then], once they are, in place of opening the one added. */
fun importBooks(store: Store, then: (() -> Unit)? = null) {
    if (!store.platform.pickFiles(setOf("epub")) { store.ownBooks.bring(it, then) }) store.notice = tr("This device has nothing to choose a file with")
}

/** Files and folders dropped on the app: books go to Your books, songs to Music. */
suspend fun takeDropped(store: Store, nav: Nav, paths: List<String>) {
    if (store.space != null) { store.notice = tr("Books and music can't be added in a private space"); return }
    val books = ArrayList<PickedFile>(); val songs = ArrayList<String>()
    fun book(p: String) { books += PickedFile(p.replace('\\', '/').substringAfterLast('/'), p, copy = false) }
    fun end(p: String) = p.substringAfterLast('.', "").lowercase()
    for (p in paths) when (end(p)) {
        "epub" -> book(p); in songEnds -> songs += p
        else -> { val under = store.platform.filesUnder(p); under.filter { end(it.path) == "epub" }.take(500).forEach { book(it.path) }; if (under.any { end(it.path) in songEnds }) songs += p }
    }
    if (songs.isNotEmpty() && store.ownSongs.files != null) { store.ownSongs.dropped(songs); nav.push(Screen.FoundMusic()) }
    if (books.isNotEmpty()) store.ownBooks.bring(books)
    if (books.isEmpty() && songs.isEmpty()) store.notice = tr("There are no books or songs in that. Books are EPUB files")
}

// Books

/** Your books: every book the profile added, on this device or another of theirs, the last added first. */
@Composable
internal fun BooksShelf(nav: Nav, edge: Dp) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current; val own = store.ownBooks
    val books = remember(own.books, store.saved.profile) { own.of(store.profile.id) }
    // Whether the devices that have the others' files answer now: asked as the shelf opens.
    LaunchedEffect(books.size) { if (books.any { it.id !in own.here }) store.nearby.lookAround() }
    if (books.isEmpty() && own.adding == null) return PhoneScroll(nav) {
        EmptyPage(Icons.book, tr("Your books"), tr("EPUB books you have as files, read here as novels are. They stay on your own devices."), emptyList()) {
            if (own.can) Ivory(tr("Import EPUB books"), Icons.plus, Modifier.focusRequester(nav.entry)) { importBooks(store) }
        }
    }
    val holders = remember(store.sync.state.kits) { store.nearby.holders() }
    BoxWithConstraints(Modifier.fillMaxWidth()) { val (cols, w) = filling(maxWidth - edge * 2, gridCard(), false, if (wide) 1 else 3)
    Margins(14.dp, 70.dp) { val barred = androidx.compose.foundation.lazy.grid.rememberLazyGridState(); LazyVerticalGrid(GridCells.Fixed(cols), Modifier.scrollBar(barred), barred, contentPadding = PaddingValues(edge, 12.dp, edge, 110.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        own.adding?.let { (i, n) -> item(key = " adding", span = { GridItemSpan(maxLineSpan) }) { Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { Busy(); Txt(tr("Adding {1} of {2}", i, n), type.label) } } }
        itemsIndexed(books, key = { _, b -> b.id }) { i, b ->
            val t = own.title(b); val here = b.id in own.here; val of = if (here) emptyList() else holders.filter { b.id in it.books }
            val near = of.any { store.nearby.reached[it.device] != false }
            Box {
                PosterCard(t, w, (if (i == 0) Modifier.focusRequester(nav.entry) else Modifier).leftFrom(nav, "book " + b.id).then(if (here || near) Modifier else Modifier.alpha(.45f)), progress = store.nearby.fetching[b.id], note = b.author, marks = false,
                    onLong = { nav.sheet = bookMenu(store, nav, b) }) { nav.leftFrom = "book " + b.id; nav.push(Screen.DetailsOf(t)) }
                // Its file is on another device: opened, it comes from there.
                if (!here) Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(26.dp).background(Color.Black.copy(alpha = .62f), CircleShape).semantics { contentDescription = tr("On another device") }, Alignment.Center) { Icon(Icons.download, 14.dp, Color.White) }
            }
        }
    } } }
}

/** What can be done with a book of the person's own, held. */
fun bookMenu(store: Store, nav: Nav, b: OwnBook): Sheet {
    val t = store.ownBooks.title(b); val here = b.id in store.ownBooks.here
    val of = store.ownBooks.holders(b.id)
    return menuOf(b.title, listOfNotNull(b.author, if (here) null else of.firstOrNull()?.let { tr("On {1}", it.name) }).joinToString("  ·  ").ifEmpty { null }, listOf(
        Doing(detailsWord(t), Icons.info) { nav.push(Screen.DetailsOf(t)) },
        Doing(if (store.isSaved(t)) tr("In my list") else tr("My list"), if (store.isSaved(t)) Icons.bookmark else Icons.plus, 2) { store.toggleSaved(t) },
        Doing(tr("Save to"), Icons.library, 2) { nav.saveTo = t },
        // Only where another device has it still: else it would be gone for good.
        if (here && of.isNotEmpty()) Doing(tr("Remove from this device"), Icons.laptop, 3, note = tr("It stays on {1}, and comes back from there when you open it", of[0].name)) { store.scope.launch { store.ownBooks.dropFile(b.id) } } else null,
        Doing(tr("Delete the book"), Icons.bin, danger = true) { nav.sheet = Sheet(tr("Delete {1}?", b.title), tr("Its file goes from every device of yours, with where you were in it"), listOf(tr("Keep it") to {}, tr("Delete") to { store.unsave(listOf(t)); store.scope.launch { store.ownBooks.delete(b.id) } })) },
    ), main = true, art = posterArt(t))
}

/** On the page of a book whose file couldn't be come by: asked for again, or chosen among this device's files. */
@Composable
internal fun OwnBookKeys(first: FocusRequester, again: () -> Unit) {
    val store = LocalStore.current
    Button(tr("Try again"), Icons.refresh, Look.Primary, Modifier.focusRequester(first)) { again() }
    if (store.ownBooks.can) Button(tr("Choose its file"), Icons.folder) { importBooks(store) { again() } }
}

/** While a book comes from another device: how much of it is here. */
@Composable
internal fun BookComing(t: Title) {
    val store = LocalStore.current
    val part = (if (t.ownBook) store.nearby.fetching[t.url] else null) ?: return
    Txt(tr("Coming from your other device: {1}%", (part * 100).toInt()), LocalType.current.label.copy(color = Ink.pandan), Modifier.padding(top = 14.dp), 2)
}

// Music

/** Offered in Your music until it was looked for once. */
@Composable
internal fun FindMusicCard(edge: Dp, nav: Nav, modifier: Modifier = Modifier) {
    val type = LocalType.current; val shape = RoundedCornerShape(18.dp)
    Row(modifier.padding(horizontal = edge).widthIn(max = 760.dp).fillMaxWidth().pressable(18.dp) { nav.push(Screen.FoundMusic()) }.background(Ink.raised, shape).padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        HueTile(MusicIcons.note, Ink.pandan, 44.dp)
        Column(Modifier.weight(1f)) {
            Txt(tr("Find my music"), type.label, maxLines = 2)
            Txt(tr("Play the songs already on this device here. What Streamlah has already isn't added again"), type.small, Modifier.padding(top = 3.dp), 4)
        }
        Icon(Icons.forward, 18.dp, Ink.mute)
    }
}

/** Another device's songs, a line to their page. */
@Composable
internal fun DeviceSongsLine(x: SongsElsewhere, edge: Dp, onClick: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    Row(Modifier.padding(horizontal = edge, vertical = 4.dp).widthIn(max = 760.dp).fillMaxWidth().pressable(14.dp, onClick = onClick).background(Ink.raised, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 11.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(Icons.phone, 19.dp, Ink.pandan)
        Txt(tr("On {1}", store.nearby.nameOf(x.device)), type.label, Modifier.weight(1f), 2)
        Txt(counted(x.songs.size, "song"), type.small); Icon(Icons.forward, 16.dp, Ink.mute)
    }
}

/** Find my music: while it is looked for, then what was added, the folders, and what wasn't added and why; [Screen.FoundMusic.show] a page of those. */
@Composable
fun FoundMusicScreen(screen: Screen.FoundMusic, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current; val own = store.ownSongs
    val edge = if (wide) 28.dp else 20.dp
    val first = remember { FocusRequester() }
    val files = own.files ?: run { LaunchedEffect(Unit) { nav.leave(screen) }; return }
    val why = SongSkip.entries.firstOrNull { it.name == screen.show }; val removed = screen.show == REMOVED_SONGS
    var asked by remember { mutableStateOf(false) }
    // Opened for the first time, it begins by itself; an iPhone has no folder to look in until one is chosen.
    LaunchedEffect(Unit) { own.ready(); if (screen.show.isEmpty() && !own.kept.used) { own.look(); asked = true } else if (own.folders.isEmpty()) own.seeFolders() }
    val busy = own.looking != null
    // A remote's focus comes in on the page's button; not moved again as the looking ends unless it was on what went.
    FirstFocus(first, busy)
    val list = rememberLazyListState()
    val words = rememberTextFieldState(); var opened by rememberSaveable { mutableStateOf<List<String>?>(null) }
    // A folder alone at the top is open as the page comes.
    val open = opened?.toSet() ?: own.tree.singleOrNull()?.opened().orEmpty()
    val asks = words.text.toString().trim()
    val lines = remember(own.tree, open, asks) { if (asks.isEmpty()) own.tree.lines(open) else own.tree.finding(asks) }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 110.dp) { val middle = centred(780.dp, edge); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(list), list, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 190.dp)) { grouped(10.dp) {
        when {
            why != null -> {
                val these = own.sorted.skipped.filter { it.why == why }
                item { PageHead(why.label, nav, when (why) {
                    SongSkip.Downloaded -> tr("Songs Streamlah downloaded are in Downloaded already")
                    SongSkip.InLists -> tr("These are in your playlists or liked songs. There, they play from the file on this device now")
                    SongSkip.Twice -> tr("The same song in more than one file. The one that sounds best is used")
                    SongSkip.NotMusic -> tr("Ringtones, voice messages, recordings and anything under half a minute")
                }) }
                if (these.isEmpty()) aside(tr("Nothing is left here"))
                items(these, key = { it.song.place }, contentType = { SettingRow }) { x ->
                    Pick(x.song.title, false, value = tr("Add anyway"), note = listOfNotNull(x.song.artist, x.song.place.replace('\\', '/').substringAfterLast('/')).joinToString("  ·  "), opens = false) { own.addAnyway(listOf(x.song.id)) }
                }
            }
            removed -> {
                item { PageHead(tr("Songs you removed"), nav, tr("Their files are still on this device. They don't come back by themselves")) }
                if (own.kept.removed.isEmpty()) aside(tr("Nothing is left here"))
                items(own.kept.removed.entries.toList(), key = { it.key }, contentType = { SettingRow }) { (id, name) -> Pick(name, false, value = tr("Put back"), opens = false) { own.putBack(id) } }
            }
            else -> {
                item { PageHead(tr("Find my music"), nav, if (busy) tr("You can leave this page. It goes on by itself") else tr("The songs stay where they are. Their files are never uploaded")) }
                if (busy) item(contentType = SettingRow) { Row(Modifier.fillMaxWidth().background(Ink.raised, RoundedCornerShape(14.dp)).padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { Busy(); Txt(if ((own.looking ?: 0) == 0) tr("Looking for music") else tr("Looking for music: {1}", counted(own.looking ?: 0, "song")), type.label, Modifier.weight(1f), 2) } }
                else if (files.asks) aside(tr("Streamlah isn't allowed to see the music on this device yet"), top = 6.dp)
                else {
                    item(contentType = SettingRow) { Pick(tr("Songs of yours on this device"), false, value = "${own.songs.size}", note = if (own.songs.isEmpty()) (if (own.folders.isEmpty()) tr("Add the folder your music is in") else tr("No songs were found that aren't in Streamlah already")) else tr("In Music, under On device"), opens = false) { openOnDevice(store, nav) } }
                    val skipped = SongSkip.entries.map { k -> k to own.sorted.skipped.count { it.why == k } }.filter { it.second > 0 }
                    if (skipped.isNotEmpty()) heading(tr("Not added"))
                    for ((k, n) in skipped) item(contentType = SettingRow) { Pick(k.label, false, value = "$n") { nav.push(Screen.FoundMusic(k.name)) } }
                }
                if (own.folders.isNotEmpty() || files.adds) heading(tr("Folders to look in"))
                // Searched once there are more than are seen at a glance.
                if (own.tree.sumOf { 1 + it.many } > 5) item(key = "search folders") { Field(words, tr("Search folders"), Modifier.fillMaxWidth(), icon = Icons.search) {} }
                if (lines.isEmpty() && own.tree.isNotEmpty()) aside(tr("Nothing found"))
                items(lines, key = { "f" + it.node.key }, contentType = { SettingRow }) { l -> FolderRow(l, own, l.node.key in open, { o -> opened = (if (o) open + l.node.opened() else open - l.node.key).toList() }) { f -> nav.sheet = folderMenu(store, nav, f, own.rules.looksIn(l.node.key)) } }
                if (files.adds) item(contentType = SettingRow) { Pick(tr("Add a folder"), false, icon = Icons.plus) { own.addFolder() } }
                heading(tr("From now on"))
                item(contentType = SettingRow) { AddsSongsItself() }
                if (own.kept.removed.isNotEmpty()) item(contentType = SettingRow) { Pick(tr("Songs you removed"), false, value = "${own.kept.removed.size}") { nav.push(Screen.FoundMusic(REMOVED_SONGS)) } }
            }
        }
    } } }
        if (why == null && !removed) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Ink.base.copy(alpha = 0f), Ink.base, Ink.base))).navigationBarsPadding(), Alignment.Center) {
            FlowRow(Modifier.widthIn(max = 780.dp).fillMaxWidth().padding(start = edge, end = edge, top = 26.dp, bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val fill = if (wide) Modifier else Modifier.fillMaxWidth()
                when {
                    busy -> Button(tr("Stop"), null, Look.Plain, fill.focusRequester(first)) { own.stop() }
                    files.asks -> {
                        Button(tr("Allow"), null, Look.Primary, fill.focusRequester(first)) { own.look() }
                        // Turned down before, the system may not ask again: its settings then.
                        if (asked) Button(tr("Open this device's settings"), modifier = fill) { files.openSettings() }
                    }
                    files.adds && own.folders.isEmpty() -> Button(tr("Add a folder"), Icons.plus, Look.Primary, fill.focusRequester(first)) { own.addFolder() }
                    else -> {
                        if (own.songs.isNotEmpty()) Button(tr("Open your songs"), MusicIcons.note, Look.Primary, fill.focusRequester(first)) { openOnDevice(store, nav) }
                        Button(tr("Look again"), Icons.refresh, if (own.songs.isEmpty()) Look.Primary else Look.Plain, if (own.songs.isEmpty()) fill.focusRequester(first) else fill) { own.look() }
                    }
                }
            }
        }
    }
}
/** The songs the person removed, as [Screen.FoundMusic] shows them. */
const val REMOVED_SONGS = "removed"

/**
 * One folder of Find my music: pressed it opens, and its switch turns it off with all in it; one with none in it is a switch whole.
 * On a remote or keyboard OK is the switch, Right opens it and Left closes it. [menu]: one the person added can be taken off the list.
 */
@Composable
private fun FolderRow(l: FolderLine, own: OwnSongs, open: Boolean, opens: (Boolean) -> Unit, menu: (VideoFolder) -> Unit) {
    val type = LocalType.current; val n = l.node; val rules = own.rules; val on = rules.looksIn(n.key); val end = LocalEnd.current
    val holds = n.inside.isNotEmpty() && l.at.isEmpty(); val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val added = n.root?.takeIf { it.own }; val set = { own.lookIn(n.key, !on) }
    val unlike = remember(n, rules) { n.unlike(rules) }
    val note = listOfNotNull(l.at.ifEmpty { null }, if (n.root?.there == false) tr("Not here now") else null,
        if (on || n.inside.isEmpty()) counted(n.songs, "song") else tr("Off, and folders added later too"), if (on && n.many > 0) counted(n.many, "folder") else null,
        if (unlike > 0) (if (on) tr("{1} inside off", unlike) else tr("{1} inside on", unlike)) else null).joinToString(" · ")
    var keyed by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
        val into = if (rtl) Key.DirectionLeft else Key.DirectionRight; val outOf = if (rtl) Key.DirectionRight else Key.DirectionLeft
        when {
            e.key == into && holds && !open || e.key == outOf && holds && open -> { if (e.type == KeyEventType.KeyDown) opens(!open); true }
            else -> { if (e.type == KeyEventType.KeyDown) keyed = true; false }
        }
    }.semantics { stateDescription = if (on) tr("On") else tr("Off") }.pressable(14.dp, inside = end?.ring, onLong = added?.let { f -> { menu(f) } }) { if (holds && !keyed) opens(!open) else set(); keyed = false }
        .background(Ink.raised, end?.shape ?: RoundedCornerShape(14.dp)).padding(start = 16.dp + 24.dp * minOf(l.deep, 5), end = 16.dp, top = 11.dp, bottom = 11.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(if (!holds) Icons.folder else if (open) Icons.down else if (rtl) Icons.back else Icons.forward, 18.dp, Ink.mute)
        Column(Modifier.weight(1f)) { Txt(n.label, settingName(type).let { if (on) it else it.copy(color = Ink.mute) }, maxLines = 2); Txt(note, settingNote(type), Modifier.padding(top = 3.dp), 2) }
        if (added != null) Box(Modifier.size(36.dp).pointerInput(added) { detectTapGestures { menu(added) } }.semantics { contentDescription = tr("More") }, Alignment.Center) { Icon(Icons.dots, 18.dp, Ink.mute) }
        // Its own press, for a finger or a mouse, where the line opens the folder.
        Toggle(on, Modifier.pointerInput(n.key, on) { detectTapGestures { set() } })
    }
}

private fun folderMenu(store: Store, nav: Nav, f: VideoFolder, on: Boolean) = menuOf(f.name, null, listOf(Doing(if (on) tr("Don't look in it") else tr("Look in it"), if (on) Icons.viewOff else Icons.view) { store.ownSongs.lookIn(folderKey(f.id), !on) }, Doing(tr("Take it off the list"), Icons.bin, danger = true) {
    nav.sheet = Sheet(tr("Take {1} off the list?", f.name), tr("Its songs leave Streamlah. The files stay where they are"), listOf(tr("Keep it") to {}, tr("Take it off the list") to { store.ownSongs.forgetFolder(f.id) }))
}), art = signArt(Icons.folder))

/** Whether new songs are added by themselves: on Find my music and in Settings, Downloads. */
@Composable
internal fun AddsSongsItself(modifier: Modifier = Modifier) {
    val own = LocalStore.current.ownSongs
    Pick(tr("Add new songs by itself"), own.kept.auto, value = if (own.kept.auto) tr("On") else tr("Off"), note = tr("Songs you put on this device later show up in Music when you open it"), modifier = modifier) { own.auto(!own.kept.auto) }
}

/** Music, on the songs of this device. */
fun openOnDevice(store: Store, nav: Nav) { nav.push(Screen.OwnMusic(ON_DEVICE)) }

/** What can be put in from this device, on the Add box: books and music. */
@Composable
internal fun OwnFilesCard(nav: Nav, close: () -> Unit) {
    val store = LocalStore.current; val books = store.ownBooks.can; val songs = store.ownSongs.files != null
    if (!books && !songs) return
    Column(Modifier.padding(horizontal = 20.dp).padding(top = 8.dp), Arrangement.spacedBy(10.dp)) {
        Txt(tr("From this device"), LocalType.current.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), Modifier.padding(start = 4.dp))
        MenuCard(listOfNotNull(
            if (books) MenuRow(tr("Import EPUB books"), Icons.book, note = tr("Read in the novel reader"), opens = true) { close(); importBooks(store) } else null,
            if (songs) MenuRow(tr("Find my music"), MusicIcons.note, note = tr("Songs you have here, played in Music"), opens = true) { close(); nav.push(Screen.FoundMusic()) } else null))
    }
}
