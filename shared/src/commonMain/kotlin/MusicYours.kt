package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/*
 * All of the person's music in one: the songs they liked, put in a playlist, downloaded or have on a device, whichever source each is
 * from, with the albums and artists they are of. YourSongs off the screen's thread, again a moment after any of it changes, and looked
 * up from then on: made for tens of thousands.
 */

/** The pages of Your music. */
enum class YoursTab(val word: String) { Songs("Songs"), Albums("Albums"), Artists("Artists"), Playlists("Playlists"); val label get() = tr(word) }
/** How they are in order. */
enum class YoursSort(val word: String) { Az("A to Z"), Artist("Artist"), Album("Album"), Newest("Newest first"); val label get() = tr(word) }
/** Which songs are listed. */
enum class YoursOnly(val word: String) { All("All"), Offline("Plays offline"), Device("On device"), Liked("Liked songs"); val label get() = tr(word) }

/** How a page of [YoursTab] is looked at, as the person left it: kept with their music's choices, so on each of their devices. */
@Immutable data class YoursView(val sort: YoursSort = YoursSort.Az, val covers: Boolean = false, val only: YoursOnly = YoursOnly.All) {
    /** As it is kept: names, so never renamed. */
    val kept get() = "${sort.name}|${if (covers) "covers" else "list"}|${only.name}"
    companion object {
        fun of(kept: String?, tab: YoursTab): YoursView {
            val p = kept?.split('|') ?: return YoursView(covers = tab != YoursTab.Songs)
            return YoursView(YoursSort.entries.firstOrNull { it.name == p.getOrNull(0) } ?: YoursSort.Az, p.getOrNull(1) == "covers", YoursOnly.entries.firstOrNull { it.name == p.getOrNull(2) } ?: YoursOnly.All)
        }
    }
}

/** An album's or an artist's songs that are the person's. [item]: the one saved or followed, with its page at its source. */
@Immutable class SongGroup(val id: String, val name: String, val by: String?, val songs: List<Song>, val art: String?, val item: MusicItem? = null, /** The latest any of it was added. */ val at: Long = 0, /** The year its songs are of, where the person said it. */ val year: Int? = null)

/** A name as it is put in order: its case and a leading "The" or "A" not counted. */
internal fun orderName(name: String) = name.trim().lowercase().removePrefix("the ").removePrefix("a ").trimStart { !it.isLetterOrDigit() }

@Immutable class YourSongs(val songs: List<Song>, val albums: List<SongGroup>, val artists: List<SongGroup>, private val at: Map<String, Long>) {
    fun addedAt(s: Song) = at[s.key] ?: 0L
    /** The last added, first. */
    val newest: List<Song> by lazy(LazyThreadSafetyMode.PUBLICATION) { songs.sortedByDescending(::addedAt) }
    private val byId: Map<String, SongGroup> by lazy(LazyThreadSafetyMode.PUBLICATION) { (albums + artists).associateBy { it.id } }
    fun group(id: String) = byId[id]
    fun albumsBy(artist: SongGroup) = artist.songs.mapTo(HashSet()) { it.key }.let { keys -> albums.filter { a -> a.songs.any { it.key in keys } } }

    companion object {
        /** An album's artist as its songs say it: not who else sings on one of them. */
        fun lead(artist: String) = artist.split(Regex("\\s*;\\s*|\\s+(feat\\.?|ft\\.?|featuring)\\s+", RegexOption.IGNORE_CASE), limit = 2)[0].trim().ifEmpty { artist.trim() }
        /** Whose an album is: who sings half of it or more; null where nobody does. */
        private fun whose(songs: List<Song>) = songs.mapNotNull { it.artist?.let(::lead) }.groupBy { SongSort.plain(it) }.values.maxByOrNull { it.size }?.takeIf { it.size * 2 >= songs.size }?.first()
        /** Many artists, hardly a song of each: a collection, one album. */
        private fun mixed(songs: List<Song>) = songs.mapNotNullTo(HashSet()) { s -> s.artist?.let { SongSort.plain(lead(it)) } }.let { it.size > 3 && it.size * 2 > songs.size }

        fun of(all: List<Song>, following: List<MusicItem>, kept: List<MusicItem>, at: Map<String, Long>, /** What the person said of songs, by key. */ said: Map<String, SongDetails> = emptyMap()): YourSongs {
            val seen = HashSet<String>(all.size * 2); val songs = all.filter { !it.live && it.source != Books.SOURCE && seen.add(it.key) }
            fun latest(l: List<Song>) = l.maxOfOrNull { at[it.key] ?: 0L } ?: 0L
            val albums = ArrayList<SongGroup>(); val left = kept.filter { it.kind == MusicKind.Album }.toMutableList()
            fun album(name: String, by: String?, some: List<Song>) {
                // In the album's own order, as far as the person said it.
                val l = if (said.isEmpty() || some.none { said[it.key]?.track != null }) some else some.sortedBy { said[it.key]?.track ?: Int.MAX_VALUE }
                val n = SongSort.plain(name); val a = by?.let { SongSort.plain(it) }
                val saved = left.firstOrNull { SongSort.plain(it.name) == n && (a == null || it.sub == null || SongSort.plain(it.sub).let { s -> a in s || s in a }) }?.also { left.remove(it) }
                albums += SongGroup("$OF_ALBUM$n|${a.orEmpty()}", name, by, l, l.firstNotNullOfOrNull { it.art } ?: saved?.art, saved, latest(l), if (said.isEmpty()) null else l.mapNotNull { said[it.key]?.year }.groupBy { it }.maxByOrNull { it.value.size }?.key)
            }
            for ((_, l) in songs.filter { !it.album.isNullOrBlank() }.groupBy { SongSort.plain(it.album!!) }) {
                // One album of a source is one, whoever sings on it; else two of a name are told apart by their artists.
                if (l.all { it.albumId == null } && mixed(l)) { album(l[0].album!!, null, l); continue }
                val parts = l.groupBy { s -> s.albumId?.let { "${s.source}|$it" } ?: s.artist?.let { SongSort.plain(lead(it)) } }.values.map { whose(it) to it }
                for ((_, same) in parts.groupBy { (by, _) -> by?.let { SongSort.plain(it) } }) same.flatMap { it.second }.let { album(it[0].album!!, same[0].first, it) }
            }
            for (i in left) albums += SongGroup(OF_ALBUM + i.key, i.name, i.sub, emptyList(), i.art, i)
            val follow = following.toMutableList(); val artists = ArrayList<SongGroup>()
            for ((n, l) in songs.filter { !it.artist.isNullOrBlank() }.groupBy { SongSort.plain(lead(it.artist!!)) }) {
                val f = follow.firstOrNull { SongSort.plain(it.name) == n }?.also { follow.remove(it) }
                artists += SongGroup("$OF_ARTIST$n", lead(l[0].artist!!), null, l, f?.art ?: l.firstNotNullOfOrNull { it.art }, f, latest(l))
            }
            for (i in follow) artists += SongGroup(OF_ARTIST + i.key, i.name, null, emptyList(), i.art, i)
            return YourSongs(songs, albums.distinctBy { it.id }.sortedBy { orderName(it.name) }, artists.distinctBy { it.id }.sortedBy { orderName(it.name) }, at)
        }
    }
}
/** An album or artist of [YourSongs], as a list of the person's own ([ownList]). */
const val OF_ALBUM = "al:"
const val OF_ARTIST = "ar:"

/** What a page of Your music lists now. [letters]: where each letter begins, in order; empty where it isn't by name. */
@Immutable class YoursShown(val songs: List<Song> = emptyList(), val groups: List<SongGroup> = emptyList(), val letters: List<Pair<String, Int>> = emptyList(), val lasting: String? = null) {
    companion object {
        private fun <T> letters(l: List<T>, name: (T) -> String): List<Pair<String, Int>> {
            val out = LinkedHashMap<String, Int>()
            l.forEachIndexed { i, x -> val c = orderName(name(x)).firstOrNull()?.uppercaseChar(); out.getOrPut(if (c == null || c < 'A') "#" else if (c in 'A'..'Z') "$c" else "•") { i } }
            return out.toList()
        }
        fun of(g: YourSongs, tab: YoursTab, v: YoursView, find: String, offline: (Song) -> Boolean, liked: (Song) -> Boolean): YoursShown {
            val words = find.lowercase().split(' ').filter { it.isNotBlank() }
            fun has(vararg t: String?) = words.isEmpty() || t.joinToString(" ") { it.orEmpty() }.lowercase().let { x -> words.all { it in x } }
            if (tab == YoursTab.Songs) {
                val some = g.songs.filter { s -> has(s.title, s.artist, s.album) && when (v.only) { YoursOnly.All -> true; YoursOnly.Offline -> offline(s); YoursOnly.Device -> s.source == OWN_SONGS; YoursOnly.Liked -> liked(s) } }
                fun by(f: (Song) -> String?) = some.map { Triple(f(it)?.let(::orderName).orEmpty().ifEmpty { "\uffff" }, orderName(it.title), it) }.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
                val l = when (v.sort) { YoursSort.Az -> by { it.title }; YoursSort.Artist -> by { it.artist }; YoursSort.Album -> by { it.album }; YoursSort.Newest -> some.sortedByDescending(g::addedAt) }
                return YoursShown(l, letters = when (v.sort) { YoursSort.Az -> letters(l) { it.title }; YoursSort.Artist -> letters(l) { it.artist.orEmpty() }; else -> emptyList() }, lasting = lasting(l))
            }
            val some = (if (tab == YoursTab.Albums) g.albums else g.artists).filter { has(it.name, it.by) }
            val l = when (v.sort) { YoursSort.Newest -> some.sortedByDescending { it.at }; YoursSort.Artist -> some.sortedBy { orderName(it.by ?: it.name) }; else -> some }
            return YoursShown(groups = l, letters = if (v.sort == YoursSort.Newest) emptyList() else letters(l) { if (v.sort == YoursSort.Artist) it.by ?: it.name else it.name })
        }
    }
}

/** Keeps [all] as the person's music is now, while a page that shows it is open. */
class MusicYours(private val store: Store) {
    var all by mutableStateOf<YourSongs?>(null); private set
    private var made: List<Any?>? = null
    /** When a song of a source came into the person's lists, as this device saw it: their own files and downloads say it themselves. Of this device alone. */
    private var seen: HashMap<String, Long>? = null

    private fun parts(): List<Any?> = listOf(store.space, store.saved.music.liked, store.saved.music.lists, store.saved.music.following, store.saved.music.kept, store.downloads.songsHere, store.ownSongs.sorted, store.ownSongs.elsewhere, store.saved.music.details)
    private fun same(a: List<Any?>?, b: List<Any?>) = a != null && a.indices.all { a[it] === b[it] }

    suspend fun keep() = snapshotFlow { parts() }.collectLatest { p -> if (!same(made, p)) { if (all != null) delay(300); gather(p) } }
    suspend fun ready(): YourSongs { val p = parts(); return all?.takeIf { same(made, p) } ?: gather(p) }

    private suspend fun gather(p: List<Any?>): YourSongs {
        val m = store.saved.music; val here = store.downloads.songsHere; val own = store.ownSongs.sorted.added; val mine = store.ownSongs.songs
        val downs = store.downloads.all.mapNotNull { d -> d.song?.let { it.key to d.at } }; val others = store.ownSongs.notHere().flatMap { it.songs }
        val hidden = store.space != null; val now = store.platform.now()
        val g = withContext(Dispatchers.Default) {
            val lists = m.liked + m.lists.flatMap { it.songs }; val at = HashMap<String, Long>()
            for (s in own) at["$OWN_SONGS|${s.id}"] = s.at
            for ((k, t) in downs) at[k] = t
            if (!hidden) {
                val file = seen ?: runCatching { store.platform.read(SEEN) }.getOrNull().let { text -> HashMap<String, Long>().also { h -> if (text != null) { h[""] = 0; for (l in text.lines()) l.substringAfter('\t', "").takeIf { it.isNotEmpty() }?.let { k -> h[k] = l.substringBefore('\t').toLongOrNull() ?: 0 } } } }
                // What was there before this began to be noted isn't new.
                val first = "" !in file; val fresh = lists.filter { it.key !in at && it.key !in file }
                for (s in fresh) file[s.key] = if (first) 0 else now
                if (first || fresh.isNotEmpty()) { file[""] = 0; val live = lists.mapTo(HashSet()) { it.key }; file.keys.retainAll { it.isEmpty() || it in live }; runCatching { store.platform.write(SEEN, file.entries.filter { it.key.isNotEmpty() }.joinToString("\n") { "${it.value}\t${it.key}" }) } }
                seen = file; for (s in lists) if (s.key !in at) file[s.key]?.let { at[s.key] = it }
            }
            YourSongs.of(lists + here + mine + others, m.following, m.kept, at, m.details.associateBy { it.key })
        }
        made = p; all = g; return g
    }
    private companion object { const val SEEN = "music-added.txt" }
}

/** What one source answered a search with; null while it is asked. [albums], [artists]: the person's own. */
@Immutable class SourceAnswer(val id: String, val name: String, val found: MusicFound?, val failed: Boolean = false, val albums: List<SongGroup> = emptyList(), val artists: List<SongGroup> = emptyList())

/** A search through the person's music and every source: theirs at once, each source as it answers, each in its place from the start. */
class MusicSearch(private val store: Store, /** Music's own page: what is found is joined too ([once]). */ private val joins: Boolean = false) {
    val query = TextFieldState()
    var answers by mutableStateOf<List<SourceAnswer>?>(null); private set
    /** What was found, each song once; null until there is something to show of it. */
    var once by mutableStateOf<FoundOnce?>(null); private set
    /** All, or one kind ([KINDS]); a source shown whole. */
    var kind by mutableIntStateOf(0)
    var whole by mutableStateOf<String?>(null)
    /** The one source whose songs are shown, where the search was narrowed to it. */
    var only by mutableStateOf<String?>(null)
    /** Where the person had a song found play from instead, by its [OneSong.key]: the source. */
    val picked = mutableStateMapOf<String, String>()
    val searching get() = answers?.any { it.found == null } == true
    /** All that came so far, from all of them; null where nothing is searched. */
    val found: MusicFound? get() = answers?.fold(MusicFound()) { a, b -> b.found?.let { a + it } ?: a }
    /** What was searched for, as typed. */
    var asked = ""; private set
    private var turn = 0
    private val joining = Mutex()

    suspend fun run() {
        val q = query.text.toString().trim(); val mine = ++turn; whole = null
        if (q.isEmpty()) { clear(); return }
        // A link (a playlist of Spotify's…) is only for those that take one.
        val link = q.startsWith("https://") || q.startsWith("http://"); val chosen = store.music.saved.sources.order.isNotEmpty()
        val all = store.music.listed().let { l -> if (link) l.filter { it.takesLinks } else if (chosen) l else l.sortedBy { if (it.id.startsWith("subsonic:")) 0 else if (it.id == RadioBrowser.ID) 3 else if (it.catalogue) 2 else 1 } }
        val yours = if (link) null else yours(q)
        if (mine != turn) return
        asked = q; answers = listOfNotNull(yours) + all.map { SourceAnswer(it.id, it.name, null) }; once = null; picked.clear()
        if (only != null && all.none { it.id == only }) only = null
        val joiner = if (joins) withContext(Dispatchers.Default) { SongJoiner(q, chosen, yours?.found?.tracks.orEmpty()) } else null
        // The first answers wait for each other a moment, so that the best of them is on top from the start: what shows then stays where it is.
        var open = false
        suspend fun show() = joining.withLock { if (joiner != null && open && mine == turn) { val was = once; val sight = if (kind == 0) SIGHT else Int.MAX_VALUE
            val now = withContext(Dispatchers.Default) { joiner.now(was, sight) }; if (mine == turn && (!now.empty || !searching)) once = now } }
        coroutineScope {
            val wait = launch { delay(TOGETHER); open = true; show() }
            val asked = all.mapIndexed { i, s -> launch {
                val got = try { withTimeoutOrNull(30_000) { s.search(q) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                if (joiner != null && got != null) joining.withLock { withContext(Dispatchers.Default) { joiner.add(s.id, s.name, i, s.catalogue, got) } }
                if (mine == turn) answers = answers?.map { if (it.id == s.id) SourceAnswer(s.id, s.name, got ?: MusicFound(), failed = got == null) else it }
                show()
            } }
            asked.joinAll(); wait.cancel()
        }
        open = true; show()
    }
    private suspend fun yours(q: String): SourceAnswer? {
        val g = store.music.yours.ready(); val words = q.lowercase().split(' ').filter { it.isNotBlank() }
        return withContext(Dispatchers.Default) {
            fun has(vararg t: String?) = t.joinToString(" ") { it.orEmpty() }.lowercase().let { x -> words.all { it in x } }
            // Those whose own name says it before those whose album does.
            val songs = g.songs.filter { has(it.title, it.artist, it.album) }.sortedBy { if (has(it.title)) 0 else 1 }.take(200)
            val a = SourceAnswer(YOURS, "", MusicFound(songs), albums = g.albums.filter { has(it.name, it.by) }.sortedBy { if (has(it.name)) 0 else 1 }.take(60), artists = g.artists.filter { has(it.name) }.take(60))
            a.takeIf { songs.isNotEmpty() || a.albums.isNotEmpty() || a.artists.isNotEmpty() }
        }
    }
    fun clear() { turn++; answers = null; once = null; whole = null; only = null; kind = 0; picked.clear() }
    companion object { /** How long the first answers wait for each other. */ private const val TOGETHER = 1_500L; /** How many songs are in sight under All. */ const val SIGHT = 6; const val YOURS = "yours"; val KINDS = listOf("All", "Songs", "Albums", "Artists", "Playlists") }
}

/** One thing a search found, a line of its own. */
internal class Hit(val key: String, val song: Song? = null, val item: MusicItem? = null, val group: SongGroup? = null)
internal fun hits(a: SourceAnswer, kind: Int, whole: Boolean, most: Int): Pair<List<Hit>, Boolean> {
    val f = a.found ?: return emptyList<Hit>() to false
    val songs = f.tracks.map { Hit("s" + it.key, song = it) } ; val radio = f.stations.map { Hit("r" + it.key, song = it) }
    val albums = a.albums.map { Hit(it.id, group = it) } + f.albums.map { Hit("i" + it.key, item = it) }; val artists = a.artists.map { Hit(it.id, group = it) } + f.artists.map { Hit("i" + it.key, item = it) }
    val lists = f.playlists.map { Hit("i" + it.key, item = it) }
    val all = when (kind) { 1 -> songs; 2 -> albums; 3 -> artists; 4 -> lists; else -> songs + artists + albums + lists + radio }.distinctBy { it.key }
    if (whole || all.size <= most) return all to false
    if (kind != 0) return all.take(most) to true
    // A little of each kind, the songs first.
    val some = (songs.take(most - 2 + (if (artists.isEmpty()) 1 else 0) + if (albums.isEmpty()) 1 else 0) + artists.take(1) + albums.take(1) + lists.take(1) + radio.take(most)).distinctBy { it.key }.take(most)
    return some to true
}

/** What a search found, source by source: [answers] as the page read them, so that one coming while the list is laid out waits for the next time. */
internal fun LazyListScope.answered(find: MusicSearch, answers: List<SourceAnswer>, edge: Dp, nav: Nav, store: Store, two: Boolean) {
    val m = store.music
    kinds(find, edge, nav)
    if (answers.isEmpty()) { item { Txt(tr("Nothing found"), LocalType.current.body, Modifier.padding(edge)) }; return }
    for (a in answers) {
        val one = find.only ?: find.whole
        if (one != null && one != a.id) continue
        val (some, more) = hits(a, find.kind, one == a.id, if (two) 6 else 5)
        // Nothing of this kind of the person's own: not worth a heading.
        if (a.id == MusicSearch.YOURS && some.isEmpty()) continue
        item(key = "h " + a.id) {
            val type = LocalType.current
            Row(Modifier.fillMaxWidth().padding(start = edge, end = edge - 8.dp, top = 22.dp, bottom = 6.dp).heightIn(min = 34.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(if (a.id == MusicSearch.YOURS) tr("Your music") else a.name, type.row.copy(fontSize = 19.sp), Modifier.weight(1f))
                val end = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                when {
                    a.found == null -> Txt(tr("Looking"), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.SemiBold), end)
                    a.failed -> Txt(tr("It didn't answer"), type.small.copy(color = Ink.mute), end)
                    some.isEmpty() -> Txt(tr("Nothing found"), type.small.copy(color = Ink.mute), end)
                    more -> Txt(tr("More"), type.small.copy(color = Ink.mute), Modifier.pressable(10.dp) { find.whole = a.id }.then(end))
                    find.whole == a.id -> Txt(tr("Show less"), type.small.copy(color = Ink.mute), Modifier.pressable(10.dp) { find.whole = null }.then(end))
                }
            }
        }
        val tracks = a.found?.tracks.orEmpty()
        itemsIndexed(some.chunked(if (two) 2 else 1), key = { i, _ -> "a ${a.id} $i" }, contentType = { _, _ -> "hit" }) { _, line ->
            Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(28.dp)) {
                for (h in line) Box(Modifier.weight(1f)) {
                    h.song?.let { s -> SongLine(s, null, Modifier, { songSheet(store, nav, s) }, where = a.id == MusicSearch.YOURS) { m.playFound(s, tracks) } }
                    h.item?.let { i -> ThingLine(i.name, listOfNotNull(i.kind.label, i.sub).joinToString(" · "), i.art, i.kind == MusicKind.Artist) { nav.push(Screen.MusicOf(i)) } }
                    h.group?.let { g -> GroupLine(g, nav, kind = true) }
                }
                if (two && line.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** An album, artist or playlist as a line of a list. */
@Composable
internal fun ThingLine(name: String, sub: String?, art: String?, round: Boolean, cover: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val type = LocalType.current
    Row(Modifier.fillMaxWidth().pressable(8.dp, onClick = onClick).padding(vertical = 5.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (cover != null) cover() else Art(name, art, 46.dp, round = round, radius = 4.dp)
        Column(Modifier.weight(1f)) { Txt(name, type.label); if (!sub.isNullOrEmpty()) Txt(sub, type.small) }
        Icon(Icons.forward, 16.dp, Ink.mute)
    }
}
/** What is said under an album's or artist's name: whose, and how many songs are the person's. */
private fun SongGroup.said(kind: Boolean) = listOfNotNull(if (!kind) null else if (id.startsWith(OF_ALBUM)) MusicKind.Album.label else MusicKind.Artist.label,
    by ?: tr("Various artists").takeIf { id.startsWith(OF_ALBUM) && songs.isNotEmpty() }, counted(songs.size, "song").takeIf { songs.isNotEmpty() && (kind || id.startsWith(OF_ARTIST)) }).joinToString(" · ")
/** An album or artist opened: the person's songs of it; one saved or followed with none of them here, its source's page. */
internal fun openGroup(g: SongGroup, nav: Nav) { val i = g.item; if (i != null && (g.songs.isEmpty() || i.kind == MusicKind.Album)) nav.push(Screen.MusicOf(i)) else nav.push(Screen.OwnMusic(g.id)) }
@Composable internal fun GroupLine(g: SongGroup, nav: Nav, kind: Boolean) = ThingLine(g.name, g.said(kind), g.art, g.id.startsWith(OF_ARTIST)) { openGroup(g, nav) }
@Composable internal fun GroupTile(g: SongGroup, w: Dp, nav: Nav) { val round = g.id.startsWith(OF_ARTIST); Tile(g.name, g.said(false), w, round, cover = { Art(g.name, g.art, it, round, 12.dp) }) { openGroup(g, nav) } }

// The page

/** The lists at the side of a wide screen are the page there: which of [YoursTab] is a [MusicStore.pane]. */
internal const val TAB_PANE = "tab:"
internal fun tabOf(pane: String?): YoursTab? = pane?.takeIf { it.startsWith(TAB_PANE) }?.let { p -> YoursTab.entries.firstOrNull { it.name == p.removePrefix(TAB_PANE) } }
/** A wide screen has the side bar; not a television, whose remote would cross it each time. */
@Composable internal fun hasRail() = LocalWide.current && !LocalStore.current.platform.isTv
internal fun openTab(tab: YoursTab, rail: Boolean, store: Store, nav: Nav) { if (rail) store.music.pane = TAB_PANE + tab.name else nav.push(Screen.YourMusic(tab)) }

internal fun MusicStore.viewOf(tab: YoursTab) = YoursView.of(saved.choices.views[tab.name], tab)
internal fun MusicStore.view(tab: YoursTab, v: YoursView) = choose { it.copy(views = it.views + (tab.name to v.kept)) }

@Composable
internal fun rememberYours(tab: YoursTab, find: String): YoursShown? {
    val store = LocalStore.current; val m = store.music; val v = m.viewOf(tab); val g = m.yours.all
    val here = store.downloads.songsHere; val own = store.ownSongs.sorted; val liked = m.saved
    return produceState<YoursShown?>(null, g, tab, v, find, if (v.only == YoursOnly.Offline) here else null, if (v.only == YoursOnly.Offline) own else null, if (v.only == YoursOnly.Liked) liked.liked else null, Lang.code) {
        if (g != null && tab != YoursTab.Playlists) value = withContext(Dispatchers.Default) { YoursShown.of(g, tab, v, find, store::playsOffline, liked::likes) }
    }.value
}

private fun yoursSorts(tab: YoursTab) = if (tab == YoursTab.Songs) YoursSort.entries else if (tab == YoursTab.Albums) listOf(YoursSort.Az, YoursSort.Artist, YoursSort.Newest) else listOf(YoursSort.Az, YoursSort.Newest)

/** How the page is sorted, which songs, and as a list or covers. */
@Composable
private fun YoursControls(tab: YoursTab, nav: Nav, edge: Dp, count: Int?) {
    val store = LocalStore.current; val m = store.music; val v = m.viewOf(tab); val wide = LocalWide.current
    if (tab == YoursTab.Playlists) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = edge, vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        HeadPill(MusicIcons.sort, v.sort.label) { val all = yoursSorts(tab); nav.sheet = Sheet(tr("Sort"), null, all.map { s -> s.label to { m.view(tab, v.copy(sort = s)) } }, chosen = all.indexOf(v.sort)) }
        if (tab == YoursTab.Songs) {
            if (wide) SlidingChoice(YoursOnly.entries.map { it.label }, v.only.ordinal, quiet = true) { m.view(tab, v.copy(only = YoursOnly.entries[it])) }
            else HeadPill(MusicIcons.offline, YoursOnly.Offline.label, v.only == YoursOnly.Offline) { m.view(tab, v.copy(only = if (v.only == YoursOnly.Offline) YoursOnly.All else YoursOnly.Offline)) }
        }
        SlidingChoice(listOf(tr("List"), tr("Covers")), if (v.covers) 1 else 0, quiet = true) { m.view(tab, v.copy(covers = it == 1)) }
        if (count != null && tab != YoursTab.Songs) Txt(counted(count, if (tab == YoursTab.Albums) "album" else "artist"), LocalType.current.small)
    }
}

/** What [tab] lists. [columns]: as a table, where a mouse is. */
private fun LazyListScope.yoursLines(tab: YoursTab, shown: YoursShown?, find: String, edge: Dp, fit: Across, nav: Nav, store: Store, columns: Boolean) {
    val m = store.music; val v = m.viewOf(tab)
    if (tab == YoursTab.Playlists && m.shared.asks.isNotEmpty()) { listAsks(store, nav, edge); item(key = "after asked") { Spacer(Modifier.height(18.dp)) } }
    if (tab == YoursTab.Playlists) return playlistTiles("lists", edge, fit, nav, store, wide = columns)
    if (shown == null) { item(key = "wait") { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Busy() } }; return }
    val count = if (tab == YoursTab.Songs) shown.songs.size else shown.groups.size
    if (count == 0) { item(key = "none") { Txt(if (find.isNotBlank() || v.only != YoursOnly.All) tr("Nothing found") else tr("What you like, download or put in a playlist shows here."), LocalType.current.body, Modifier.padding(edge), 4) }; return }
    if (tab != YoursTab.Songs) {
        if (v.covers) grid("g" + tab.name, count, edge, fit) { i, w -> GroupTile(shown.groups[i], w, nav) }
        else itemsIndexed(shown.groups, key = { _, g -> g.id }, contentType = { _, _ -> "group" }) { _, g -> Box(Modifier.padding(horizontal = edge)) { GroupLine(g, nav, kind = false) } }
        return
    }
    if (v.covers) return grid("songs", count, edge, fit) { i, w -> shown.songs[i].let { s -> Tile(s.title, s.artist, w, onLong = { songSheet(store, nav, s) }, cover = { Art(s.title, s.art, it, radius = 12.dp) }) { m.player.play(shown.songs, i) } } }
    if (columns) item(key = "columns") { SongColumns(edge, album = true) }
    itemsIndexed(shown.songs, key = { _, s -> "y" + s.key }, contentType = { _, _ -> "song" }) { i, s ->
        SongLine(s, null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s) }, index = if (columns) i + 1 else null, where = true, onAdd = { addToSheet(store, nav, listOf(s)) }) { m.player.play(shown.songs, i) }
    }
}

/** Beside the side bar: a page of Your music under its name, with Play and Shuffle and a field to find in it. */
internal fun LazyListScope.yoursPane(tab: YoursTab, shown: YoursShown?, find: TextFieldState, edge: Dp, fit: Across, nav: Nav, store: Store) {
    val m = store.music; val songs = shown?.songs.orEmpty()
    item(key = "yours head") {
        val type = LocalType.current
        Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = edge), Arrangement.spacedBy(10.dp), Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Txt(tab.label, type.hero.copy(fontSize = 44.sp, lineHeight = 48.sp))
                    if (tab == YoursTab.Songs && shown != null) Txt(listOfNotNull(counted(songs.size, "song"), shown.lasting).joinToString(" · "), type.small, Modifier.padding(top = 4.dp))
                }
                if (store.ownSongs.files != null) Button(tr("Find my music"), Icons.plus, Look.Plain) { nav.push(Screen.FoundMusic()) }
                if (songs.isNotEmpty()) { Button(tr("Play"), Icons.play, Look.Primary) { m.player.play(songs, 0) }; Button(tr("Shuffle"), MusicIcons.shuffle, Look.Plain) { m.player.play(songs, 0, shuffle = true) } }
            }
            if (tab != YoursTab.Playlists) Field(find, tr("Find in your music"), Modifier.padding(horizontal = edge).padding(top = 16.dp).widthIn(max = 420.dp).fillMaxWidth(), icon = Icons.search, onClear = { find.edit { replace(0, length, "") } }) {}
            YoursControls(tab, nav, edge, shown?.groups?.size)
            if (tab == YoursTab.Playlists) Spacer(Modifier.height(16.dp))
        }
    }
    yoursLines(tab, shown, find.text.toString(), edge, fit, nav, store, columns = true)
}

/** Your music's Songs, Albums, Artists and Playlists on a phone or a television. */
@Composable
fun YourMusicScreen(screen: Screen.YourMusic, nav: Nav) {
    val store = LocalStore.current; val m = store.music; val type = LocalType.current; val wide = LocalWide.current; val tv = store.platform.isTv
    val edge = if (tv) 40.dp else if (wide) 28.dp else 20.dp; val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { m.listed() }; LaunchedEffect(Unit) { m.yours.keep() }
    val find = rememberTextFieldState(); var finding by remember { mutableStateOf(false) }; val field = remember { FocusRequester() }; val first = remember { FocusRequester() }
    val text = find.text.toString(); val shown = rememberYours(screen.tab, text)
    LaunchedEffect(Unit) { if (tv && !screen.begun) { screen.begun = true; first.take() } }
    LaunchedEffect(finding) { if (finding) field.take() }
    Column(Modifier.fillMaxSize().ground()) {
        Row(Modifier.fillMaxWidth().clearOfTop().padding(start = if (tv) edge else 14.dp, end = edge - 10.dp, top = if (tv) 24.dp else 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            if (!tv) BackKey(nav, Modifier)
            Txt(tr("Your music"), type.title.copy(fontSize = if (tv) 28.sp else 22.sp, lineHeight = 32.sp), Modifier.weight(1f))
            if (screen.tab != YoursTab.Playlists) Tap(Icons.search, finding, said = tr("Find in your music")) { finding = !finding; if (!finding) find.edit { replace(0, length, "") } }
        }
        if (finding && screen.tab != YoursTab.Playlists) Field(find, tr("Find in your music"), Modifier.padding(horizontal = edge).padding(top = 10.dp).fillMaxWidth().focusRequester(field), icon = Icons.search, onClear = { find.edit { replace(0, length, "") } }) {}
        // A choice of four in a phone's width, along where a language's words are longer.
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = edge).padding(top = 14.dp)) { SlidingChoice(YoursTab.entries.map { it.label }, screen.tab.ordinal, focus = first) { screen.tab = YoursTab.entries[it] } }
        YoursControls(screen.tab, nav, edge, shown?.groups?.size)
        key(screen.tab) {
            val list = rememberLazyListState(); val songs = screen.tab == YoursTab.Songs && shown != null && shown.songs.isNotEmpty(); val covers = m.viewOf(screen.tab).covers
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val rail = if (tv || shown == null || shown.letters.size < 5 || (shown.songs.size + shown.groups.size) < 30) emptyList() else shown.letters
                val end = if (rail.isEmpty()) edge else edge + 8.dp
                val fit = tilesIn(maxWidth - (end - edge) * 2, edge)
                LazyColumn(Modifier.fillMaxSize().padding(end = end - edge).then(if (rail.isEmpty()) Modifier.scrollBar(list) else Modifier), list, contentPadding = PaddingValues(top = 6.dp, bottom = 190.dp)) {
                    if (songs) item(key = "shuffle") {
                        Row(Modifier.padding(horizontal = edge).fillMaxWidth().pressable(8.dp) { m.player.play(shown.songs, 0, shuffle = true) }.padding(vertical = 5.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                            Box(Modifier.size(46.dp).background(Ink.pandan.copy(alpha = .16f), RoundedCornerShape(8.dp)), Alignment.Center) { Icon(MusicIcons.shuffle, 20.dp, Ink.pandan) }
                            Column(Modifier.weight(1f)) { Txt(tr("Shuffle all"), type.label); Txt(counted(shown.songs.size, "song"), type.small) }
                        }
                    }
                    yoursLines(screen.tab, shown, text, edge, fit, nav, store, columns = false)
                }
                if (rail.isNotEmpty()) Letters(rail, Modifier.align(Alignment.CenterEnd).padding(bottom = 90.dp)) { at -> scope.launch { list.scrollToItem((if (songs) 1 else 0) + if (covers) at / fit.across else at) } }
            }
        }
    }
}

/** The letters at the side of a long list: touched or run along, the list goes to where each begins. */
@Composable
private fun Letters(letters: List<Pair<String, Int>>, modifier: Modifier, go: (Int) -> Unit) {
    val goes by rememberUpdatedState(go); var on by remember(letters) { mutableIntStateOf(-1) }
    Column(modifier.width(26.dp).heightIn(max = 460.dp).clearAndSetSemantics {}.pointerInput(letters) { awaitEachGesture {
        fun to(y: Float) { val i = (y / size.height * letters.size).toInt().coerceIn(0, letters.lastIndex); if (i != on) { on = i; goes(letters[i].second) } }
        val d = awaitFirstDown(); d.consume(); to(d.position.y)
        while (true) { val c = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break; if (!c.pressed) break; c.consume(); to(c.position.y) }
        on = -1
    } }) {
        letters.forEachIndexed { i, (l, _) -> Box(Modifier.weight(1f, fill = false).heightIn(max = 19.dp).fillMaxWidth(), Alignment.Center) { Txt(l, LocalType.current.small.copy(fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = if (i == on) Ink.pandan else Ink.mute)) } }
    }
}

// Its front

/** How many songs, albums, artists and playlists are the person's: each opens its page. [across]: how many in a line. */
@Composable
internal fun YoursTiles(across: Int, nav: Nav, modifier: Modifier = Modifier) {
    val store = LocalStore.current; val m = store.music; val g = m.yours.all; val rail = hasRail(); val type = LocalType.current
    fun count(t: YoursTab) = when (t) { YoursTab.Songs -> g?.songs?.size; YoursTab.Albums -> g?.albums?.size; YoursTab.Artists -> g?.artists?.size; YoursTab.Playlists -> m.saved.lists.size + m.saved.kept.size + if (m.saved.liked.isEmpty()) 0 else 1 }
    Column(modifier, Arrangement.spacedBy(10.dp)) {
        for (line in YoursTab.entries.chunked(across)) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), Arrangement.spacedBy(if (across == 4 && !LocalWide.current) 8.dp else 10.dp)) {
            // Four on a phone: its sign over its word; where there is room, beside it.
            for (t in line) { val card = Modifier.weight(1f).fillMaxHeight().pressable(16.dp) { openTab(t, rail, store, nav) }.background(Ink.raised, RoundedCornerShape(16.dp)).border(1.dp, Ink.ivory.copy(alpha = .06f), RoundedCornerShape(16.dp))
                if (across == 4 && !LocalWide.current) Column(card.padding(horizontal = 3.dp, vertical = 10.dp), Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) {
                    Icon(iconOf(t), 19.dp, Ink.pandan)
                    Txt(t.label, type.label.copy(fontSize = if (t.label.length > 11) 10.sp else 12.sp, lineHeight = 15.sp, textAlign = TextAlign.Center), Modifier.padding(top = 3.dp), maxLines = 2)
                    Txt(count(t)?.let { grouped(it) }.orEmpty(), type.small.copy(fontSize = 11.sp, lineHeight = 14.sp))
                } else Row(card.padding(12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    HueTile(iconOf(t), Ink.pandan, 40.dp)
                    Column(Modifier.weight(1f)) { Txt(t.label, type.label, maxLines = 1); Txt(count(t)?.let { grouped(it) }.orEmpty(), type.small) }
                }
            }
        }
    }
}
internal fun iconOf(t: YoursTab): ImageVector = when (t) { YoursTab.Songs -> MusicIcons.note; YoursTab.Albums -> MusicIcons.disc; YoursTab.Artists -> MusicIcons.person; YoursTab.Playlists -> MusicIcons.queue }
/** 1,204. */
internal fun grouped(n: Int) = "$n".reversed().chunked(3).joinToString(",").reversed()

/** The front of Your music: the last song, what was played lately, all there is by kind, what came last, and the playlists. */
internal fun LazyListScope.yoursFront(g: YourSongs?, edge: Dp, nav: Nav, store: Store, wide: Boolean, rail: Boolean) {
    val m = store.music; val saved = m.saved
    // Known to be empty, not only unread yet.
    if (g != null && saved.recent.isEmpty() && g.songs.isEmpty() && g.albums.isEmpty() && g.artists.isEmpty() && saved.lists.isEmpty() && saved.kept.isEmpty()) return firstTime(edge, nav, store, wide)
    fun list(id: String) { if (rail) m.pane = id else nav.push(Screen.OwnMusic(id)) }
    // Under the search, all four in one line; beside a side bar, with the last song. A computer's bar says what plays, so there the last song isn't said twice.
    val barred = rail && store.platform.hasWindow && m.player.now.let { it != null && it.source != Books.SOURCE }
    if (!rail || barred || saved.recent.isEmpty()) item(key = "tiles") { YoursTiles(4, nav, Modifier.padding(horizontal = edge).padding(top = 14.dp)) }
    listAsks(store, nav, edge)
    item(key = "together") { TogetherLine(nav, Modifier.padding(horizontal = edge).padding(top = 14.dp)) }
    if (store.ownSongs.offers) item(key = "find mine") { FindMusicCard(edge, nav, Modifier.padding(top = 14.dp)) }
    if (saved.recent.isNotEmpty() && !barred) if (rail) item(key = "pick up") { Row(Modifier.padding(top = 14.dp, end = edge), Arrangement.spacedBy(0.dp), Alignment.CenterVertically) {
        PickUp(saved.recent, edge, Modifier.weight(1f)); YoursTiles(2, nav, Modifier.width(380.dp)) } }
    else item(key = "pick up") { PickUp(saved.recent, edge, Modifier.padding(top = 14.dp)) }
    if (saved.recent.isNotEmpty()) {
        item(key = "recent h") { HeadingWith(tr("Played lately"), edge, tr("See all")) { list(MUSIC_RECENT) } }
        item(key = "recent") { RecentRow(saved.recent, edge, nav, recent = true) }
        if (!rail && !store.platform.isTv && statsHere(store)) item(key = "stats") { StatsLine(nav, Modifier.padding(horizontal = edge).padding(top = 16.dp)) }
    }
    val fresh = g?.newest.orEmpty().take(20)
    if (fresh.isNotEmpty()) {
        item(key = "fresh h") { HeadingWith(tr("Recently added"), edge, tr("See all")) { m.view(YoursTab.Songs, m.viewOf(YoursTab.Songs).copy(sort = YoursSort.Newest, only = YoursOnly.All)); openTab(YoursTab.Songs, rail, store, nav) } }
        item(key = "fresh") { RecentRow(fresh, edge, nav, recent = false) }
    }
    val artists = artistsLately(saved.recent)
    if (artists.isNotEmpty()) {
        item(key = "sung h") { HeadingWith(tr("Artists played lately"), edge, tr("See all")) { nav.push(Screen.OwnMusic(ARTISTS_LATELY)) } }
        item(key = "sung") { LazyRow(contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            itemsIndexed(artists.take(20), key = { _, a -> a.first }) { _, a -> ArtistLately(a, g, if (wide) 136.dp else 104.dp, nav) } } }
    }
    val liked = saved.liked.filter { !it.live }
    if (liked.isNotEmpty()) {
        item(key = "liked h") { HeadingWith(tr("Liked songs"), edge, tr("See all")) { list(LIKED) } }
        item(key = "liked") { RecentRow(liked, edge, nav, recent = false) }
    }
    if (saved.following.isNotEmpty()) item(key = "artists") { Spacer(Modifier.height(20.dp)); MusicRow(MusicShelf(tr("Artists you follow"), items = saved.following), edge, nav) }
}

/** The way to Statistics, with how long was listened this week. */
@Composable
private fun StatsLine(nav: Nav, modifier: Modifier) { val store = LocalStore.current; val type = LocalType.current; val week = rememberThisWeek()
    Row(modifier.fillMaxWidth().pressable(16.dp) { openStats(nav, store) }.background(Ink.raised, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 13.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Icon(MusicIcons.chart, 20.dp, Ink.pandan)
        Column(Modifier.weight(1f)) { Txt(tr("Statistics"), type.label.copy(fontSize = 15.sp)); Txt(if (week != null && week >= 60_000L) tr("{1} this week", howLong(week)) else tr("What you listen to most, and when"), type.small, Modifier.padding(top = 2.dp)) }
        Icon(if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) Icons.back else Icons.forward, 14.dp, Ink.mute)
    } }

/** Who sang what was played lately, the last first, each with a song of theirs. */
internal fun artistsLately(recent: List<Song>): List<Pair<String, Song>> = recent.filter { !it.live && it.source != Books.SOURCE && !it.artist.isNullOrBlank() }.map { YourSongs.lead(it.artist!!) to it }.distinctBy { SongSort.plain(it.first) }
/** One of them: their picture where the person follows them, else the cover of the song. */
@Composable
private fun ArtistLately(a: Pair<String, Song>, g: YourSongs?, w: Dp, nav: Nav) {
    val m = LocalStore.current.music; val (name, s) = a
    val art = remember(name, m.saved.following, g) { val n = SongSort.plain(name); m.saved.following.firstOrNull { it.art != null && SongSort.plain(it.name) == n }?.art ?: s.art ?: g?.group(OF_ARTIST + n)?.art }
    Tile(name, null, w, round = true, cover = { Art(name, art, it, round = true) }) { m.openArtist(nav, s) }
}
/** All of them, a page of their own. */
@Composable
internal fun ArtistsLately(nav: Nav) {
    val store = LocalStore.current; val m = store.music; val tv = store.platform.isTv; val edge = if (tv) 40.dp else if (LocalWide.current) 28.dp else 20.dp
    LaunchedEffect(Unit) { m.yours.keep() }
    val all = remember(m.saved.recent) { artistsLately(m.saved.recent) }; val g = m.yours.all; val list = rememberLazyListState(); val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (tv) first.take() }
    BoxWithConstraints(Modifier.fillMaxSize().ground()) { val fit = tilesIn(maxWidth, edge)
        LazyColumn(Modifier.fillMaxSize().scrollBar(list), list, contentPadding = PaddingValues(bottom = 190.dp)) {
            item(key = "head") { Row(Modifier.fillMaxWidth().clearOfTop().padding(start = if (tv) edge else 14.dp, end = edge, top = if (tv) 24.dp else 12.dp, bottom = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                if (!tv) BackKey(nav, Modifier)
                Txt(tr("Artists played lately"), LocalType.current.title.copy(fontSize = if (tv) 28.sp else 22.sp, lineHeight = 32.sp), Modifier.weight(1f), 2)
            } }
            grid("sung", all.size, edge, fit) { i, w -> Box(if (i == 0) Modifier.focusRequester(first) else Modifier) { ArtistLately(all[i], g, w, nav) } }
        }
    }
}

/** Nothing here yet: the two ways to begin, and the radio, which needs neither. */
private fun LazyListScope.firstTime(edge: Dp, nav: Nav, store: Store, wide: Boolean) {
    item(key = "begin") {
        val cards = listOfNotNull<@Composable (Modifier) -> Unit>(
            { x -> BeginCard(Icons.globe, tr("Add a source"), tr("YouTube Music, Spotify, Apple Music, your own server and more"), tr("Add a source"), Icons.plus, true, x) { nav.push(Screen.Extensions(Kind.Music)) } },
            if (store.ownSongs.files == null) null else { x -> BeginCard(Icons.folder, tr("Songs already on this device?"), tr("Streamlah finds them and puts them in order. The files stay where they are"), tr("Find my music"), Icons.search, store.platform.isTv.not(), x) { nav.push(Screen.FoundMusic()) } },
        ).let { if (store.platform.isTv) it else it.reversed() }
        if (wide) Row(Modifier.padding(horizontal = edge).padding(top = 18.dp).height(IntrinsicSize.Min), Arrangement.spacedBy(16.dp)) { for (c in cards) c(Modifier.weight(1f).fillMaxHeight()) }
        else Column(Modifier.padding(horizontal = edge).padding(top = 18.dp), Arrangement.spacedBy(12.dp)) { for (c in cards) c(Modifier.fillMaxWidth()) }
    }
    item(key = "radio") { Spacer(Modifier.height(22.dp)); MusicRow(MusicShelf(tr("Radio"), items = radioTags.take(8).map { MusicItem(MusicKind.Stations, "tag:$it", tr(radioTagWord(it)), RadioBrowser.ID) }), edge, nav) }
}
@Composable
private fun BeginCard(icon: ImageVector, title: String, about: String, act: String, sign: ImageVector, main: Boolean, modifier: Modifier, go: () -> Unit) = Column(modifier.background(Ink.raised, RoundedCornerShape(22.dp)).border(1.dp, Ink.ivory.copy(alpha = .07f), RoundedCornerShape(22.dp)).padding(22.dp)) {
    val type = LocalType.current
    HueTile(icon, Ink.pandan, 46.dp)
    Txt(title, type.title.copy(fontSize = 20.sp, lineHeight = 25.sp), Modifier.padding(top = 16.dp), 3); Txt(about, type.body.copy(color = Ink.mute), Modifier.padding(top = 5.dp, bottom = 16.dp), 4)
    Spacer(Modifier.weight(1f, fill = false)); Button(act, sign, if (main) Look.Primary else Look.Plain, Modifier.fillMaxWidth(), onClick = go)
}

// Songs put in a playlist

/** Songs to put in a playlist: what was played lately and the person's own first, then whatever is searched for, in every source. A press adds one, another takes it out again. */
@Composable
fun AddSongsScreen(screen: Screen.AddSongs, nav: Nav) {
    val store = LocalStore.current; val m = store.music; val type = LocalType.current; val wide = LocalWide.current; val tv = store.platform.isTv; val edge = if (tv) 40.dp else if (wide) 28.dp else 20.dp
    val into = m.saved.lists.firstOrNull { it.id == screen.id } ?: run { LaunchedEffect(Unit) { nav.leave(screen) }; return }
    val find = remember { MusicSearch(store) }; val first = remember { FocusRequester() }; val list = rememberLazyListState()
    LaunchedEffect(Unit) { m.listed() }; LaunchedEffect(Unit) { m.yours.keep() }; LaunchedEffect(Unit) { if (store.platform.keys) first.take() }
    // Looked for once the typing rests.
    LaunchedEffect(Unit) { snapshotFlow { find.query.text.toString().trim() }.collectLatest { q -> if (q.isEmpty()) find.clear() else { delay(600); find.run() } } }
    val scope = rememberCoroutineScope()
    val inside = remember(into.songs) { into.songs.mapTo(HashSet()) { it.key } }
    // Read here, not in the list: an answer that comes while it is laid out would change it under way.
    val g = m.yours.all; val recent = m.saved.recent; val answers = find.answers
    val offered = remember(g, recent) { recent.filter { !it.live && it.source != Books.SOURCE }.take(12) to g?.newest.orEmpty() }
    Column(Modifier.fillMaxSize().ground()) {
        Row(Modifier.fillMaxWidth().clearOfTop().padding(start = if (tv) edge else 14.dp, end = edge, top = if (tv) 24.dp else 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            if (!tv) BackKey(nav, Modifier)
            Column(Modifier.weight(1f)) { Txt(tr("Add songs"), type.title.copy(fontSize = 22.sp, lineHeight = 26.sp)); Txt(into.name + " · " + counted(into.songs.size, "song"), type.small) }
            Button(tr("Done"), look = Look.Primary) { nav.leave(screen) }
        }
        Field(find.query, tr("Songs, artists, albums"), Modifier.padding(horizontal = edge).padding(top = 12.dp, bottom = 6.dp).widthIn(max = 720.dp).fillMaxWidth().focusRequester(first), icon = Icons.search, onClear = { find.query.edit { replace(0, length, "") }; find.clear() }) { scope.launch { find.run() } }
        fun pick(s: Song) { val at = m.saved.lists.firstOrNull { it.id == screen.id }?.songs?.indexOfFirst { it.key == s.key } ?: -1; if (at >= 0 && !m.shared.mayRemove(screen.id, s)) store.notice = tr("Only who added it can take it out") else if (at >= 0) m.removeFrom(screen.id, at) else m.addTo(screen.id, listOf(s)) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().scrollBar(list), list, contentPadding = PaddingValues(bottom = 190.dp)) {
            fun lines(k: String, l: List<Song>) = itemsIndexed(l, key = { i, s -> "$k$i" + s.key }, contentType = { _, _ -> "add" }) { _, s -> AddLine(s, s.key in inside, Modifier.padding(horizontal = edge)) { pick(s) } }
            if (answers == null) {
                if (offered.first.isNotEmpty()) { heading(tr("Played lately"), edge); lines("r", offered.first) }
                if (offered.second.isNotEmpty()) { heading(tr("Your music"), edge); lines("y", offered.second) }
            } else {
                for (a in answers) {
                    if (a.id == RadioBrowser.ID) continue
                    val songs = a.found?.tracks.orEmpty(); if (a.found != null && songs.isEmpty()) continue
                    item(key = "h " + a.id) { Row(Modifier.fillMaxWidth().padding(horizontal = edge).padding(top = 20.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Txt(if (a.id == MusicSearch.YOURS) tr("Your music") else a.name, type.row.copy(fontSize = 19.sp), Modifier.weight(1f)); if (a.found == null) Txt(tr("Looking"), type.small.copy(color = Ink.pandan, fontWeight = FontWeight.SemiBold)) } }
                    lines(a.id, songs.take(20))
                }
                if (answers.all { it.found != null && it.found.tracks.isEmpty() }) item { Txt(tr("Nothing found"), type.body, Modifier.padding(edge)) }
            }
        }
    }
}
@Composable
private fun AddLine(s: Song, on: Boolean, modifier: Modifier, pick: () -> Unit) {
    val type = LocalType.current; val store = LocalStore.current
    Row(modifier.fillMaxWidth().pressable(8.dp, onClick = pick).semantics { if (on) contentDescription = tr("Added") }.padding(vertical = 5.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Art(s.title, s.art, 46.dp, radius = 4.dp)
        Column(Modifier.weight(1f)) { Txt(s.title, type.label); Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) { if (store.playsOffline(s)) OfflineMark(13.dp); Txt(listOfNotNull(s.artist, placeOf(store, s)).joinToString(" · "), type.small) } }
        Box(Modifier.size(34.dp).background(if (on) Ink.pandan else Ink.ivory.copy(alpha = .08f), CircleShape), Alignment.Center) { Icon(if (on) Icons.check else Icons.plus, 17.dp, if (on) Ink.on else Ink.ivory) }
    }
}
