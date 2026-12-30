package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Edit details: what a song of the person's is, found by its name or typed, its cover with it. A phone has the fields, then what was
 * found on a page of its own; a computer has both side by side; a television, where typing is slow, begins with what was found.
 */

/** A song being edited: what is in its fields, and what was found for it. */
private class SongEdit(private val store: Store, val song: Song, private val scope: CoroutineScope) {
    private val m = store.music
    private var had by mutableStateOf(m.saved.detailsFor(song))
    /** As its file, or its source, has it. */
    val was = had?.was ?: song
    private val begun = had?.over(song) ?: song
    val title = TextFieldState(begun.title); val artist = TextFieldState(begun.artist.orEmpty()); val album = TextFieldState(begun.album.orEmpty())
    val year = TextFieldState(had?.year?.toString().orEmpty()); val track = TextFieldState(had?.track?.toString().orEmpty())
    var art by mutableStateOf(begun.art); private set
    var picture by mutableStateOf(had?.picture); private set
    /** It was filled in from what was found. */
    var filled by mutableStateOf(false); private set

    private fun TextFieldState.said() = text.toString().trim().ifEmpty { null }
    val now: SongDetails get() = SongDetails(title.said() ?: was.title, artist.said(), album.said(), year.said()?.toIntOrNull(), track.said()?.toIntOrNull(), art, picture, was)
    /** Something is another than its file says; than what was saved. */
    val edited by derivedStateOf { !now.same }
    val changed by derivedStateOf { title.said() != null && now.takeIf { !it.same } != had }

    fun fill(f: DetailsFound) {
        title.setTextAndPlaceCursorAtEnd(f.title); artist.setTextAndPlaceCursorAtEnd(f.artist.orEmpty()); album.setTextAndPlaceCursorAtEnd(f.album.orEmpty())
        year.setTextAndPlaceCursorAtEnd(f.year?.toString().orEmpty()); track.setTextAndPlaceCursorAtEnd(f.track?.toString().orEmpty())
        // One that has no picture there keeps its own.
        if (f.art != null) { art = f.art; picture = null }
        filled = true; chosen = f
        job?.cancel(); job = scope.launch { val w = m.details.whole(f); if (chosen === f && w !== f) { if (year.said() == null) year.setTextAndPlaceCursorAtEnd(w.year?.toString().orEmpty()); if (track.said() == null) track.setTextAndPlaceCursorAtEnd(w.track?.toString().orEmpty()) } }
    }
    fun undo() {
        job?.cancel(); chosen = null; filled = false; art = was.art; picture = null
        title.setTextAndPlaceCursorAtEnd(was.title); artist.setTextAndPlaceCursorAtEnd(was.artist.orEmpty()); album.setTextAndPlaceCursorAtEnd(was.album.orEmpty()); year.setTextAndPlaceCursorAtEnd(""); track.setTextAndPlaceCursorAtEnd("")
    }
    fun choose() {
        val asked = store.platform.pickPicture { b -> scope.launch {
            val got = withContext(Dispatchers.Default) { chooseCover(b) }
            if (got == null) store.notice = tr("This picture can't be read") else { picture = got; art = pickAddress(got); ChosenCover.now = art!! to got }
        } }
        if (!asked) store.notice = tr("This device has nothing to choose a picture with")
    }
    fun save() { m.edit(song, now); had = m.saved.detailsFor(song); store.notice = tr("Saved") }

    val query = TextFieldState(DetailsFinder.words(was))
    var found by mutableStateOf<List<DetailsFound>?>(null); private set
    var failed by mutableStateOf<String?>(null); private set
    var chosen by mutableStateOf<DetailsFound?>(null); private set
    private var job: Job? = null; private var looking: Job? = null
    fun search() {
        looking?.cancel(); found = null; failed = null; val q = query.said() ?: run { found = emptyList(); return }
        looking = scope.launch { try { found = m.details.find(q, was) } catch (e: CancellationException) { throw e } catch (_: Throwable) { failed = tr("It didn't answer"); found = emptyList() } }
    }
}

/** The cover chosen last, before it is saved: shown on the page it is chosen on. */
internal object ChosenCover { @kotlin.concurrent.Volatile var now: Pair<String, String>? = null }

/** Its file's name, and how long it is, what it is and how good: "4:05 · MP3 · 320 kbps". */
private fun fileSaid(store: Store, s: Song): Pair<String?, String> {
    val own = store.ownSongs.ofFile(s); val d = store.downloads.song(s)
    val path = (own?.place ?: d?.path)?.replace('\\', '/')?.substringAfterLast('/'); val size = own?.size ?: d?.bytes ?: 0
    val end = path?.substringAfterLast('.', "")?.lowercase()?.takeIf { it in songEnds }
    // A lossless one says no rate: it isn't how good it is.
    val rate = if (s.ms > 0 && size > 0 && end != null && end !in setOf("flac", "wav")) (size * 8 / s.ms).toInt().takeIf { it in 24..400 } else null
    return path.takeIf { end != null } to listOfNotNull(length(s.ms).takeIf { s.ms > 0 }, end?.uppercase(), rate?.let { "$it kbps" }).joinToString(" · ")
}

@Composable
fun EditSongScreen(screen: Screen.EditSong, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val tv = store.platform.isTv; val scope = rememberCoroutineScope()
    val e = remember { SongEdit(store, screen.song, scope) }
    val (file, info) = remember { fileSaid(store, screen.song) }
    // A television begins with what was found, unless it was edited before.
    var finding by remember { mutableStateOf(tv && !e.edited) }
    val first = remember { FocusRequester() }
    fun leave() { nav.leave(screen) }
    fun find() { finding = true; if (e.found == null || e.failed != null) e.search() }
    BoxWithConstraints(Modifier.fillMaxSize().coverLight(e.now.title, e.art, .6f)) {
        val beside = !tv && maxWidth >= 1000.dp
        LaunchedEffect(beside) { if ((tv && finding || beside) && e.found == null) e.search() }
        store.platform.BackHandler(finding && !beside && !(tv && !e.filled && !e.edited)) { finding = false }
        val fields: @Composable (Modifier) -> Unit = { m -> Column(m, Arrangement.spacedBy(10.dp)) {
            Field(e.title, "", Modifier.fillMaxWidth(), ImeAction.Next, label = tr("Song title"), marked = e.now.title != e.was.title) {}
            Field(e.artist, "", Modifier.fillMaxWidth(), ImeAction.Next, label = tr("Artist"), marked = e.now.artist != e.was.artist) {}
            Field(e.album, "", Modifier.fillMaxWidth(), ImeAction.Next, label = tr("Album"), marked = e.now.album != e.was.album) {}
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(e.year, "", Modifier.weight(1f), ImeAction.Next, numeric = true, most = 4, label = tr("Year"), marked = e.now.year != null) {}
                Field(e.track, "", Modifier.weight(1f), ImeAction.Done, numeric = true, most = 3, label = tr("Track number"), marked = e.now.track != null) {}
            }
        } }
        val save: @Composable (Modifier) -> Unit = { m -> Button(tr("Save"), null, Look.Primary, m, e.changed) { e.save(); leave() } }
        val undo: @Composable (Modifier) -> Unit = { m -> if (e.edited) Button(tr("Undo all"), MusicIcons.undo, modifier = m) { e.undo() } }
        val choose: @Composable (Modifier) -> Unit = { m -> if (!tv) Button(tr("Choose a picture"), Icons.picture, modifier = m) { e.choose() } }
        val note = (if (e.filled) tr("Filled in by Find details. Change anything, then save.") + " " else "") + tr("The file itself isn't changed.")
        when {
            beside -> Column(Modifier.fillMaxSize().clearOfTop().navigationBarsPadding().padding(horizontal = 40.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 22.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    BackKey(nav); Txt(tr("Edit details"), type.title, Modifier.weight(1f)); undo(Modifier); save(Modifier)
                }
                Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(32.dp)) {
                    Column(Modifier.width(250.dp).scrolls(), Arrangement.spacedBy(12.dp)) {
                        Art(e.now.title, e.art, 250.dp, radius = 14.dp); choose(Modifier.fillMaxWidth().focusRequester(first))
                        Txt(listOfNotNull(file, info.ifEmpty { null }, tr("The file itself isn't changed.")).joinToString("\n"), type.small.copy(lineHeight = 19.sp), maxLines = 6)
                    }
                    Column(Modifier.weight(1f).scrolls()) { fields(Modifier.fillMaxWidth()) }
                    Column(Modifier.weight(1f)) {
                        Field(e.query, tr("Song, artist"), Modifier.fillMaxWidth().padding(bottom = 14.dp), icon = Icons.search) { e.search() }
                        FoundSongs(e, Modifier.weight(1f, fill = false), null) { e.fill(it) }
                    }
                }
            }
            tv -> Row(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 40.dp), Arrangement.spacedBy(48.dp)) {
                Column(Modifier.width(250.dp), Arrangement.spacedBy(6.dp)) {
                    Art(e.now.title, e.art, 250.dp, radius = 14.dp)
                    Txt(tr("Edit details"), type.title, Modifier.padding(top = 10.dp), 2); Txt(listOfNotNull(file, info.ifEmpty { null }).joinToString(" · "), type.small, maxLines = 3)
                }
                if (finding) Column(Modifier.weight(1f).fillMaxHeight().focusGroup()) {
                    var typing by remember { mutableStateOf(false) }; val words = remember { FocusRequester() }
                    if (typing) { Field(e.query, tr("Song, artist"), Modifier.fillMaxWidth().padding(bottom = 12.dp).focusRequester(words), icon = Icons.search) { e.search() }; LaunchedEffect(Unit) { words.take() } }
                    else Txt(tr("Which one is it?"), type.title, Modifier.padding(bottom = 14.dp), 2)
                    val none = e.found?.isEmpty() == true
                    // On the best of them as they come; where there are none, on what else can be done.
                    LaunchedEffect(e.found) { if (e.found != null) first.take() }
                    FoundSongs(e, Modifier.weight(1f), first) { e.fill(it); finding = false }
                    Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(10.dp)) {
                        Button(tr("Search other words"), Icons.search, modifier = if (none) Modifier.focusRequester(first) else Modifier) { typing = true }
                        Button(tr("Type it myself"), Icons.edit) { finding = false }
                    }
                } else Column(Modifier.weight(1f).fillMaxHeight().scrolls().padding(5.dp).focusGroup(), Arrangement.spacedBy(14.dp)) {
                    // Found, there is only Save left to press; to be typed, it begins with its name.
                    LaunchedEffect(Unit) { first.take() }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { save(Modifier.focusRequester(first)); Button(if (e.filled) tr("Find another") else tr("Find details"), Icons.search) { find() }; undo(Modifier) }
                    fields(Modifier.fillMaxWidth()); Txt(note, type.small, maxLines = 3)
                }
            }
            finding -> Column(Modifier.fillMaxSize().clearOfTop().navigationBarsPadding().imePadding().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) { Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
                EditHead(tr("Find details"), if (e.was.ms > 0) tr("Your file: {1}", length(e.was.ms)) else "", nav) { finding = false }
                Field(e.query, tr("Song, artist"), Modifier.fillMaxWidth().padding(bottom = 14.dp).focusRequester(first), icon = Icons.search) { e.search() }
                FoundSongs(e, Modifier.weight(1f), null) { e.fill(it); finding = false }
                Button(tr("None of these, type it myself"), Icons.edit, modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp)) { finding = false }
            } }
            else -> Column(Modifier.fillMaxSize().clearOfTop().navigationBarsPadding().imePadding().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) { Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
                EditHead(tr("Edit details"), info, nav, null)
                Column(Modifier.weight(1f).scrolls(), Arrangement.spacedBy(14.dp)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                        Art(e.now.title, e.art, 132.dp, radius = 14.dp)
                        Column(Modifier.weight(1f), Arrangement.spacedBy(10.dp)) { choose(Modifier.fillMaxWidth()); undo(Modifier.fillMaxWidth()) }
                    }
                    Button(if (e.filled) tr("Find another") else tr("Find details"), Icons.search, if (e.edited) Look.Plain else Look.Primary, Modifier.fillMaxWidth().focusRequester(first)) { find() }
                    fields(Modifier.fillMaxWidth())
                    Txt(note, type.small, Modifier.padding(bottom = 10.dp), 5)
                }
                save(Modifier.fillMaxWidth().padding(vertical = 14.dp))
            } }
        }
        if (!tv) FirstFocus(first, finding)
    }
}

@Composable
private fun EditHead(name: String, about: String, nav: Nav, back: (() -> Unit)?) = Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    val type = LocalType.current
    BackKey(nav, onBack = back)
    Column(Modifier.weight(1f)) { Txt(name, type.title.copy(fontSize = 22.sp, lineHeight = 27.sp), maxLines = 2); if (about.isNotEmpty()) Txt(about, type.small) }
}

/** What was found, the likeliest first: always the person's to choose. [first]: on the likeliest. */
@Composable
private fun FoundSongs(e: SongEdit, modifier: Modifier, first: FocusRequester?, pick: (DetailsFound) -> Unit) {
    val type = LocalType.current; val found = e.found; val beside = LocalStore.current.platform.isTv
    if (found == null) return Box(modifier.fillMaxWidth().heightIn(min = 120.dp), Alignment.Center) { Busy() }
    if (found.isEmpty()) return Box(modifier.fillMaxWidth().padding(vertical = 24.dp), Alignment.TopCenter) { Txt(e.failed ?: tr("Nothing found"), type.body.copy(textAlign = TextAlign.Center), maxLines = 3) }
    Column(modifier.fillMaxWidth().scrolls(), Arrangement.spacedBy(12.dp)) {
        Column(Modifier.fillMaxWidth().background(Ink.lineAt(.45f), RoundedCornerShape(18.dp)).padding(6.dp)) {
            found.forEachIndexed { i, f ->
                val near = f.lasts(e.was)
                Row((if (i == 0 && first != null) Modifier.focusRequester(first) else Modifier).pressable(14.dp) { pick(f) }.fillMaxWidth().padding(8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Art(f.title, f.small, 46.dp, radius = 8.dp)
                    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                        Txt(f.title, type.label, maxLines = 2)
                        Txt(listOfNotNull(f.artist, f.album, f.year?.toString(), length(f.ms).takeIf { f.ms > 0 }).joinToString(" · "), type.small, maxLines = 2)
                        if (near && !beside) SameLength(Modifier.padding(top = 4.dp))
                    }
                    if (near && beside) SameLength(Modifier)
                    if (e.chosen === f) Icon(Icons.check, 18.dp, Ink.pandan)
                }
            }
        }
        Txt(tr("Searched by name on Apple Music and Deezer. Only the words searched for are sent, never the file."), type.small, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp), 5)
    }
}

/** The length tells a song from its live version. */
@Composable
private fun SameLength(modifier: Modifier) = Box(modifier.background(Ink.pandan.copy(alpha = .14f), RoundedCornerShape(11.dp)).padding(horizontal = 10.dp, vertical = 4.dp)) {
    Txt(tr("Same length as yours"), LocalType.current.small.copy(color = Ink.pandan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
}
