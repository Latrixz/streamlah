package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException

/** What plays without a source, and what is in the folder that the list hasn't (the app installed again, its list lost): Downloads' first line, or a phone's ···. */
internal fun directActions(store: Store, nav: Nav): List<Pair<String, () -> Unit>> = listOf(
    tr("Open a file") to { if (!store.platform.pickVideo { name, url -> nav.push(playDirect(store, url, name)) }) store.notice = tr("This device can't choose files") },
    tr("Play a link") to { nav.push(Screen.PlayLink) },
    tr("Open a torrent file") to { if (!store.platform.pickTorrent { name, bytes -> playTorrentFile(store, bytes, name)?.let(nav::push) }) store.notice = tr("This device can't choose files") },
    (if (store.downloads.finding) tr("Looking for them…") else tr("Find my downloads")) to { store.downloads.findMine() },
)

/** Which title downloads found in the folder are: the person's own of that name, and what TMDB or AniList has. All in it are the one chosen. */
@Composable
fun WhichTitlePage(s: Screen.WhichTitle, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp
    val name = rememberTextFieldState(s.title.name); val first = remember { FocusRequester() }
    var anime by rememberSaveable { mutableStateOf(s.title.type in setOf("Anime", "AnimeMovie", "OVA")) }
    var asked by rememberSaveable { mutableIntStateOf(0) }
    var got by remember { mutableStateOf<List<Title>?>(null) }; var failed by remember { mutableStateOf<String?>(null) }
    // An audiobook is one of the person's own, or none: TMDB and AniList have no such.
    val book = remember(s.title) { store.books.isBook(s.title) }
    val words = remember(asked) { name.text.toString().trim() }
    val mine = remember(asked, store.saved.library, store.saved.history) { store.own().filter { t -> t.read == s.title.read && (!t.read || t.type == s.title.type) && store.books.isBook(t) == book && t.type != "Live" && t.type != MUSIC && t.source != DIRECT && t.key != s.title.key && words.isNotEmpty() && (t.name.contains(words, true) || words.contains(t.name, true) && t.name.length > 3) }.take(8) }
    LaunchedEffect(asked, anime) {
        got = null; failed = null; if (words.isEmpty() || book) { got = emptyList(); return@LaunchedEffect }
        try { got = store.explore.find(if (s.title.type == NovelParts.KIND) Exploring.Novels else if (s.title.read) Exploring.Manga else if (anime) Exploring.Anime else Exploring.Films, words).items.take(24) } catch (e: CancellationException) { throw e } catch (e: Throwable) { failed = e.message ?: tr("Couldn't reach the title list. Try again in a moment.") }
    }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    fun pick(t: Title) {
        s.onPick?.let { it(t); nav.pop(); return }
        store.downloads.retitle(s.title.key, t); nav.pop()
        // Its episodes' page was the old title's.
        if ((nav.stack.lastOrNull() as? Screen.Downloaded)?.title?.key == s.title.key) { nav.pop(); nav.push(Screen.Downloaded(t)) }
    }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 70.dp) { val middle = centred(780.dp, edge); val barred = androidx.compose.foundation.lazy.rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Column { PageName(tr("Which title is it?"), nav); Txt(if (s.onPick != null) tr("Its name and picture are those of the title you choose. The file stays as it is.") else tr("Its picture, and what your trackers are told, are those of the title you choose. The files stay as they are."), type.body, Modifier.padding(top = 8.dp), 4) } }
        item { Field(name, tr("Title"), Modifier.fillMaxWidth().focusRequester(first)) { asked++ } }
        item { FlowRow(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            if (!s.title.read && !book) SlidingChoice(listOf(tr("Films & shows"), tr("Anime")), if (anime) 1 else 0) { anime = it == 1 }
            Chip(tr("Search"), false, icon = Icons.search) { asked++ }
        } }
        if (mine.isNotEmpty()) { item { Txt(tr("In Library"), type.row, Modifier.padding(top = 8.dp)) }; items(mine, key = { "own " + it.key }) { t -> TitleLine(t) { pick(t) } } }
        if (!book) item { Txt(if (anime || s.title.read) "AniList" else "TMDB", type.row, Modifier.padding(top = 8.dp)) }
        val l = got
        if (failed != null) item { Txt(failed!!, type.body, maxLines = 4) }
        else if (l == null) item { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { Busy() } }
        else if (l.isEmpty()) item { Txt(tr("No title by that name. Try its English name."), type.body, maxLines = 3) }
        else items(l, key = { it.key }) { t -> TitleLine(t) { pick(t) } }
    } } }
}
/** A title to choose: its poster, its name, what it is and its year. */
@Composable
private fun TitleLine(t: Title, onPick: () -> Unit) {
    val store = LocalStore.current; val type = LocalType.current
    Row(Modifier.fillMaxWidth().pressable(14.dp) { onPick() }.background(Ink.raised, RoundedCornerShape(14.dp)).padding(10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Poster(t, 44.dp, 64.dp, radius = 8.dp) {}
        Column(Modifier.weight(1f)) {
            Txt(t.name, type.label, maxLines = 2)
            Txt(listOfNotNull(if (t.read) null else if (t.isFilm) tr("Film") else tr("Series"), t.year?.toString(), store.source(t.source)?.name.takeIf { !t.explored }).joinToString("  ·  "), type.small, maxLines = 1)
        }
    }
}

/** An address to play, with the page it came from where its server wants that. */
@Composable
fun PlayLinkPage(nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val edge = if (wide) 28.dp else 20.dp
    val address = remember { TextFieldState() }; val from = remember { TextFieldState() }
    val first = remember { FocusRequester() }
    var said by remember { mutableStateOf<Outcome?>(null) }
    if (store.platform.keys) LaunchedEffect(Unit) { first.take() }
    fun play() {
        val u = address.text.toString().trim()
        if (!Regex("^((https?|file|content)://|magnet:\\?).+", RegexOption.IGNORE_CASE).matches(u)) { said = bad(tr("That isn't an address. It begins with http:// or https://")); return }
        nav.pop(); nav.push(playDirect(store, u, null, from.text.toString().trim().ifEmpty { null }))
    }
    Box(Modifier.fillMaxSize().ground(), Alignment.TopCenter) { Margins(150.dp, 70.dp) { val middle = centred(780.dp, edge); val barred = androidx.compose.foundation.lazy.rememberLazyListState(); LazyColumn(Modifier.fillMaxSize().then(middle.modifier).focusGroup().scrollBar(barred), barred, contentPadding = PaddingValues(middle.side, 28.dp + barHeight(), middle.side, 120.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Column { PageName(tr("Play a link"), nav); Txt(tr("The address of a video: a file on your NAS or computer shared over the web, or a stream (.m3u8, .mp4, .mkv)."), type.body, Modifier.padding(top = 8.dp), 3) } }
        said?.let { s -> item { Said(s) } }
        item { Field(address, tr("Address"), Modifier.fillMaxWidth().focusRequester(first), ImeAction.Go) { play() } }
        item { Field(from, tr("The page it is on (if its server asks)"), Modifier.fillMaxWidth(), ImeAction.Go) { play() } }
        item { Box(Modifier.padding(top = 4.dp)) { Button(tr("Play"), Icons.play, Look.Primary) { play() } } }
    } } }
}
