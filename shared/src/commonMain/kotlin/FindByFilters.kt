package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/*
 * Something found by filters alone, with no title typed (a tester on Telegram, 2782): Search's genre cards, what TMDB or AniList has for
 * the filters, and under it the rows of the person's own sources that say the same ("Korean Dramas"). Extensions can't be asked for a
 * genre, a year or a country: CloudStream gives them a search by name and rows with names of their own.
 */

/** The order titles found by filters alone come in. */
enum class FindOrder(val word: String) { Popular("Popular"), New("Newest"), Best("Best rated"); val label get() = tr(word) }

// ---- The rows of sources that say what a filter does ----

/** Places and the languages of them, as sources write them in the names of rows. */
private val places = mapOf(
    "kr" to "korea|korean|kdrama|kdramas|k drama|k dramas", "jp" to "japan|japanese|jdrama|jdramas|j drama|j dramas", "cn" to "china|chinese|mandarin|cdrama|cdramas|c drama|c dramas|donghua",
    "tw" to "taiwan|taiwanese", "hk" to "hong kong|hongkong|cantonese", "th" to "thailand|thai", "ph" to "philippines|philippine|filipino|pinoy|tagalog", "my" to "malaysia|malaysian|malay", "sg" to "singapore|singaporean",
    "id" to "indonesia|indonesian", "vn" to "vietnam|vietnamese", "in" to "india|indian", "hi" to "hindi|bollywood", "kn" to "kannada", "ta" to "tamil|kollywood", "te" to "telugu|tollywood", "ml" to "malayalam",
    "bn" to "bengali|bangla", "mr" to "marathi", "pa" to "punjabi", "us" to "american|hollywood", "en" to "english", "gb" to "british|uk", "ca" to "canada|canadian", "au" to "australia|australian",
    "es" to "spanish", "spain" to "spain", "fr" to "france|french", "de" to "germany|german", "it" to "italy|italian", "pt" to "portuguese", "br" to "brazil|brazilian", "tr" to "turkey|turkish", "mx" to "mexico|mexican",
    "ru" to "russia|russian", "ar" to "arabic|arab|egyptian", "latin" to "latin|latino|latina",
).mapValues { it.value.split('|') }
/** Of them, those a language (as first made in) and a country go with. */
private val spokenIn = mapOf("en" to "en us gb ca au", "zh" to "cn tw", "cn" to "hk", "ko" to "kr", "ja" to "jp", "hi" to "hi", "kn" to "kn", "ta" to "ta", "te" to "te", "ml" to "ml", "bn" to "bn", "mr" to "mr", "pa" to "pa", "th" to "th", "vi" to "vn",
    "id" to "id", "ms" to "my", "tl" to "ph", "es" to "es spain mx", "fr" to "fr", "de" to "de", "it" to "it", "pt" to "pt br", "tr" to "tr", "ru" to "ru", "ar" to "ar").mapValues { it.value.split(' ').toSet() }
private val madeIn = mapOf("KR" to "kr", "JP" to "jp", "CN" to "cn", "TW" to "tw", "HK" to "hk", "TH" to "th", "PH" to "ph", "MY" to "my", "SG" to "sg", "ID" to "id", "VN" to "vn", "IN" to "in hi kn ta te ml bn mr pa", "US" to "us", "GB" to "gb", "CA" to "ca",
    "AU" to "au", "ES" to "spain", "FR" to "fr", "DE" to "de", "IT" to "it", "TR" to "tr", "MX" to "mx", "BR" to "br").mapValues { it.value.split(' ').toSet() }
/** Genres, as sources write them. Western isn't among them: many mean the West by it. */
private val genreWords = mapOf(
    "Action" to "action", "Adventure" to "adventure|adventures", "Animation" to "animation|animated|cartoon|cartoons", "Comedy" to "comedy|comedies|funny", "Crime" to "crime|crimes", "Documentary" to "documentary|documentaries",
    "Family" to "family", "Fantasy" to "fantasy", "History" to "history|historical", "Horror" to "horror", "Kids" to "kids|children", "Music" to "music|musical|musicals", "Mystery" to "mystery|mysteries|suspense", "Reality" to "reality",
    "Romance" to "romance|romantic", "Sci-Fi" to "sci fi|scifi|science fiction", "Thriller" to "thriller|thrillers", "War" to "war", "Sports" to "sport|sports", "Supernatural" to "supernatural", "Psychological" to "psychological",
    "Slice of Life" to "slice of life", "Mecha" to "mecha", "Ecchi" to "ecchi", "Mahou Shoujo" to "mahou shoujo|magical girl",
).mapValues { it.value.split('|') }

/** Spoken over in another language: not where it was made. */
private val dubbed = listOf("dub", "dubbed", "dubbing", "dual audio", "multi audio")

/** The one filter of [s] a source's row can say by its name (a genre, a language or a country), alone; null with none, another or several: a row can't be narrowed. */
fun oneFilter(s: Seek): Seek? = listOf(Seek(genre = s.genre), Seek(language = s.language), Seek(country = s.country)).singleOrNull { it.any }?.takeIf { it == s }

/** Whether a source's row called [label] is of [want] ([oneFilter]) and of nothing else besides: "Popular Korean Movies" for Korean, not "Korean and Japanese" nor "Hindi Dubbed". */
fun rowSays(label: String, want: Seek): Boolean {
    val plain = Labels.plain(label)
    val means = Labels.meant[plain] ?: Labels.meant[plain.trimStart { !it.isLetterOrDigit() }] ?: label
    val text = " " + means.lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else ' ' }.joinToString("").trim().replace(Regex(" +"), " ") + " "
    fun has(w: String) = " $w " in text
    if (dubbed.any(::has)) return false
    fun said(all: Map<String, List<String>>) = all.filterValues { l -> l.any(::has) }.keys
    val where = want.language?.let { spokenIn[it] } ?: want.country?.let { madeIn[it] }
    if (where != null) return said(places).let { it.isNotEmpty() && where.containsAll(it) }
    val genre = want.genre ?: return false
    val of = said(genreWords)
    // Asian sites call every series a drama: only a row called just that is of the genre.
    if (genre == "Drama") return text.trim() == "drama"
    return genre in of && (of.size == 1 || of == setOf("Action", "Adventure"))
}

/** A row of one of the person's sources that says what was filtered by, its titles so far. */
class SourceRow(val source: Source, val row: Row, val pager: Pager)

/** The rows of the person's sources for one filter alone, the best sources first, a few at a time; kept while a title of theirs is open. */
@Stable
class SourceRows(private val store: Store) {
    var rows by mutableStateOf<List<SourceRow>>(emptyList()); private set
    /** Sources that have such a row by its name: null until that is known. */
    var known by mutableStateOf<Int?>(null); private set
    var busy by mutableStateOf(false); private set
    private var asked: Any? = null
    private var job: Job? = null; private var turn = 0
    /** There are some, or may yet be: what TMDB has is a row above them then, not a page. */
    val some get() = (known ?: 0) > 0 && (busy || rows.isNotEmpty())

    fun ask(media: Media, everywhere: Boolean, only: Source?, seek: Seek) {
        val want = oneFilter(seek); val key = listOf(media, everywhere, only?.id, want, store.saved.profile, store.space, store.sources.size)
        if (key == asked) return
        asked = key; job?.cancel(); rows = emptyList(); busy = false; known = if (want == null) 0 else null
        if (want == null) return
        // By its turn, not its job: one that ends at once ends before the job is known.
        busy = true; val mine = ++turn
        job = store.scope.launch {
            try {
                val pool = if (only != null) listOf(only) else store.searchOrder(media, everywhere).filter { !store.resting(it.id) }
                val few = store.platform.lowMemory || store.platform.engineAtOnce != Int.MAX_VALUE
                val theirs = pool.mapNotNull { s -> s.sections.distinct().filter { rowSays(it, want) }.take(2).takeIf { it.isNotEmpty() }?.let { s to it } }.take(if (few) 4 else 8)
                known = theirs.size
                val gate = Semaphore(if (few) 1 else 3)
                val coming = theirs.map { (s, names) -> async { gate.withPermit { names.mapNotNull { n -> one(s, n) } } } }
                // In the sources' order, each as it and those before it have answered.
                for (c in coming) rows = rows + c.await()
            } catch (e: CancellationException) { throw e } catch (_: Throwable) { if (known == null) known = 0 } finally { if (turn == mine) busy = false }
        }
    }
    private suspend fun one(s: Source, section: String): SourceRow? {
        val r = try { withTimeoutOrNull(20_000) { store.sectionRow(s, section) } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: return null
        return store.pages(r, s, kept = false)?.let { SourceRow(s, r, it) }
    }
}

// ---- The genre cards ----

/** A genre's card: its two colours and its sign. */
class GenreLook(val from: Color, val to: Color, val icon: ImageVector)
fun genreLook(genre: String): GenreLook = when (genre) {
    "Comedy" -> GenreLook(Color(0xFF8A6420), Color(0xFF2E210D), Icons.laugh)
    "Romance" -> GenreLook(Color(0xFF8C3450), Color(0xFF2F111C), Icons.heart)
    "Action" -> GenreLook(Color(0xFF94452A), Color(0xFF32160D), Icons.swords)
    "Thriller" -> GenreLook(Color(0xFF2B6A72), Color(0xFF0E2629), Icons.view)
    "Horror" -> GenreLook(Color(0xFF4C3A86), Color(0xFF19132E), Icons.ghost)
    "Family" -> GenreLook(Color(0xFF3A6E44), Color(0xFF132718), Icons.home)
    "Crime" -> GenreLook(Color(0xFF34508C), Color(0xFF111B30), Icons.fingerprint)
    "Fantasy" -> GenreLook(Color(0xFF74408C), Color(0xFF27152F), Icons.wand)
    "Mystery" -> GenreLook(Color(0xFF3B4A66), Color(0xFF131924), Icons.zoom)
    "Drama" -> GenreLook(Color(0xFF7A3B3B), Color(0xFF2A1414), Icons.mask)
    "Sci-Fi" -> GenreLook(Color(0xFF1F6B8A), Color(0xFF0B2530), Icons.ufo)
    "Animation" -> GenreLook(Color(0xFF8A5220), Color(0xFF2E1B0B), Icons.rainbow)
    "Kids" -> GenreLook(Color(0xFF7D6A1E), Color(0xFF2A240A), Icons.baby)
    "Adventure" -> GenreLook(Color(0xFF3F6B32), Color(0xFF152411), Icons.compass)
    "Slice of Life" -> GenreLook(Color(0xFF6B5A3A), Color(0xFF241E13), Icons.coffee)
    "Supernatural" -> GenreLook(Color(0xFF5A3A7A), Color(0xFF1E1329), Icons.sparkle)
    "Sports" -> GenreLook(Color(0xFF2E7358), Color(0xFF0F271E), Icons.ball)
    else -> GenreLook(Color(0xFF4A4F5C), Color(0xFF181A1F), Icons.star)
}
/** The eight genres (nine, where three stand in a line) [what] has cards for, of films or shows alone where that is chosen ([kind]): one it has nothing of gives its place to the next. */
fun genreCards(what: Exploring, kind: String?, most: Int = 8): List<String> = when (what) {
    Exploring.Films, Exploring.Shorts -> listOf("Comedy", "Romance", "Action", "Thriller", "Horror", "Family", "Crime", "Fantasy", "Mystery", "Drama", "Sci-Fi", "Animation", "Kids")
        .filter { g -> val (film, show) = genres.getValue(g); if (what == Exploring.Shorts) show != null else if (kind == "tv") show != null || g in showTags else if (kind == "movie") film != null else film != null || show != null }
        // Shows have one number for two of them (Fantasy and Sci-Fi): one card.
        .let { l -> if (what == Exploring.Shorts || kind == "tv") l.distinctBy { genres.getValue(it).second ?: it } else l }
    else -> listOf("Romance", "Comedy", "Action", "Fantasy", "Slice of Life", "Horror", "Mystery", "Sci-Fi", "Drama")
}.take(most)

/** The searches made before, a line of them to press; held, one can be taken away. */
@Composable
fun RecentSearches(all: List<String>, edge: Dp, onClear: () -> Unit, onLong: (String) -> Unit, onPick: (String) -> Unit) {
    val type = LocalType.current; val drag = rememberLazyListState()
    Column(Modifier.padding(bottom = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = edge, end = edge - 10.dp, bottom = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Txt(tr("Recent"), type.row, Modifier.weight(1f))
            Box(Modifier.pressable(14.dp, onClick = onClear).padding(horizontal = 10.dp, vertical = 6.dp)) { Txt(tr("Clear"), type.small) }
        }
        Margins(edge, edge) { LazyRow(Modifier.mouseDrags(drag).focusGroup(), drag, PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(all, key = { it }) { q -> Chip(q, false, onLong = { onLong(q) }, icon = Icons.clock, iconTint = Ink.mute) { onPick(q) } }
        } }
    }
}

/** Not sure what to watch?: a card for each of a few genres, in a colour of its own with two posters of it, or its sign where graphics are light or there are none. */
@Composable
fun GenreCards(what: Exploring, kind: String?, columns: Int, edge: Dp, onAll: () -> Unit, onPick: (String) -> Unit) {
    val store = LocalStore.current; val type = LocalType.current; val x = store.explore
    val all = genreCards(what, kind, if (columns == 3) 9 else 8); val pictured = !store.light && !Lite.on && !store.platform.lowMemory && !store.adult
    if (pictured) LaunchedEffect(what) { x.genrePictures.load(what) }
    val pictures = if (pictured) x.genrePictures.of(what) else emptyMap()
    Column(Modifier.padding(horizontal = edge).padding(bottom = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Txt(if (what == Exploring.Manga || what == Exploring.Novels) tr("Not sure what to read?") else tr("Not sure what to watch?"), type.title.copy(fontSize = 21.sp, lineHeight = 26.sp), Modifier.weight(1f), 2)
            Row(Modifier.pressable(14.dp, onClick = onAll).padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { Txt(tr("All filters"), type.small); Icon(Icons.forward, 14.dp, Ink.mute) }
        }
        Column(Modifier.focusGroup(), Arrangement.spacedBy(12.dp)) {
            for (line in all.chunked(columns)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                for (g in line) GenreCard(g, pictures[g].orEmpty(), Modifier.weight(1f)) { onPick(g) }
                repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun GenreCard(genre: String, pictures: List<String>, modifier: Modifier, onClick: () -> Unit) {
    val type = LocalType.current; val tv = LocalStore.current.platform.isTv
    val look = remember(genre) { genreLook(genre) }; val shape = RoundedCornerShape(18.dp); val white = Color(0xFFF5F1E8)
    Box(modifier.pressable(18.dp, onClick = onClick).height(104.dp).clip(shape).background(Brush.linearGradient(listOf(look.from, look.to))).border(1.dp, Color.White.copy(alpha = .09f), shape)) {
        if (pictures.size < 2) Icon(look.icon, 32.dp, white.copy(alpha = .8f), Modifier.align(Alignment.BottomEnd).padding(13.dp))
        else {
            // The first behind, leaning away; the shadows are what a television is slow to draw.
            GenrePoster(pictures[1], -9f, .75f, !tv, Modifier.align(Alignment.TopEnd).offset((-46).dp, 42.dp))
            GenrePoster(pictures[0], 9f, 1f, !tv, Modifier.align(Alignment.TopEnd).offset((-8).dp, 28.dp))
        }
        Txt(tr(genre), type.label.copy(color = white, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 19.sp), Modifier.padding(start = 14.dp, end = 12.dp, top = 12.dp), 2)
    }
}
@Composable
private fun GenrePoster(url: String, turned: Float, alpha: Float, shadow: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(8.dp)
    Box(modifier.graphicsLayer { rotationZ = turned; this.alpha = alpha }.then(if (shadow) Modifier.shadow(8.dp, shape) else Modifier)) {
        Poster(Title("", url, TMDB), 58.dp, 87.dp, url = url, radius = 8.dp, standIn = {})
    }
}

/** Filters, a round key beside the search box, lit while any is in use. */
@Composable
fun FiltersButton(lit: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val name = tr("Filters")
    Box(modifier.pressable(27.dp, onClick = onClick).size(54.dp).background(if (lit) Ink.pandan else Ink.raised, RoundedCornerShape(27.dp)).semantics { contentDescription = name }, Alignment.Center) { Icon(Icons.options, 21.dp, if (lit) Ink.on else Ink.ivory) }
}

// ---- What was found ----

/** Titles as a page, [columns] across, more as its end comes: Explore's in Search. */
fun LazyListScope.titlePage(p: Pager, columns: Int, w: Dp, edge: Dp, opened: String?, back: FocusRequester, first: FocusRequester, id: (Title) -> String, onOpen: (Title) -> Unit) {
    items(p.items.chunked(columns), key = { " x" + it[0].key }, contentType = { 1 }) { line ->
        Row(Modifier.padding(start = edge, end = edge, bottom = 20.dp), Arrangement.spacedBy(14.dp)) {
            for (t in line) PosterCard(t, w, if (opened == id(t)) Modifier.focusRequester(back) else if (t === p.items[0]) Modifier.focusRequester(first) else Modifier) { onOpen(t) }
        }
    }
    // One that failed isn't asked again by itself: it would be, over and over.
    if (p.more && p.failed == null) item(key = " more") { LaunchedEffect(p.items.size, p.loading) { if (!p.loading) p.next() }; Box(Modifier.fillMaxWidth().padding(20.dp), Alignment.Center) { Busy() } }
}

/**
 * What the filters alone find: Explore's titles in the order chosen, a page of them; with one filter that rows of the person's sources
 * say too, a row of them and those rows under it.
 */
fun LazyListScope.foundByFilters(xf: Screen.ExploreFind, mine: SourceRows, nav: Nav, store: Store, columns: Int, eachW: Dp, cardW: Dp, edge: Dp, wide: Boolean, first: FocusRequester, back: FocusRequester, kind: String?, inUse: List<Pair<String, () -> Unit>> = emptyList()) {
    val p = xf.pager?.takeIf { xf.asked.isEmpty() }; val whose = if (xf.what.tmdb) "TMDB" else "AniList"
    fun open(t: Title, id: String) { nav.foundOpened = id; nav.push(Screen.DetailsOf(t)) }
    item(key = " order") {
        val order: @Composable () -> Unit = { SlidingChoice(FindOrder.entries.map { it.label }, xf.order.ordinal, height = 34.dp) { xf.order = FindOrder.entries[it] } }
        if (wide) FlowRow(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 14.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Txt(tr("Titles"), LocalType.current.row); Txt(whose, LocalType.current.small.copy(color = Ink.mute)); order()
            for ((name, off) in inUse) key(name) { Chip(name, true, after = Icons.close) { off() } }
        }
        // On a phone whose they are goes where a long language leaves it no room.
        else FlowRow(Modifier.fillMaxWidth().padding(start = edge, end = edge, bottom = 14.dp), Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically, maxLines = 1) { order(); Txt(whose, LocalType.current.small.copy(color = Ink.mute)) }
    }
    val failed = xf.failed
    if (failed != null) item(key = " failed") { Txt(failed, LocalType.current.body, Modifier.padding(horizontal = edge).padding(bottom = 20.dp), 4) }
    else if (p == null || mine.known == null) item(key = " busy") { Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(14.dp)) { repeat(columns) { Bone(Modifier.size(eachW, eachW * 1.5f), 10.dp) } } }
    else if (p.items.isEmpty() && !p.more) item(key = " none") { Txt(tr("Nothing matches these choices"), LocalType.current.body, Modifier.padding(horizontal = edge).padding(bottom = 20.dp), 2) }
    else if (!mine.some) titlePage(p, columns, eachW, edge, nav.foundOpened, back, first, { EXPLORED + it.key }) { open(it, EXPLORED + it.key) }
    else item(key = " explore") {
        val s = xf.seek; val name = s.genre?.let { tr(it) } ?: s.language?.let { tr(exploreLanguages.getValue(it)) } ?: s.country?.let { countryShown(it) } ?: tr("Titles")
        TitleRow(name, p.items, cardW, edge, {}, first, back = nav.foundOpened?.removePrefix(EXPLORED)?.let { name + it } to back, pager = p, onAll = { nav.push(Screen.Listing(name, whose, p)) }) { open(it, EXPLORED + it.key) }
    }
    // The person's own sources' rows, each saying whose it is.
    for (r in mine.rows) {
        val shown = r.pager.items.filter { searchFits(it, kind, null, null) }
        if (shown.isNotEmpty()) item(key = "of-" + r.source.id + "|" + r.row.section + "|" + r.row.name) {
            val id = r.source.id + "|" + r.row.name
            TitleRow(r.row.name, shown, cardW, edge, {}, null, back = nav.foundOpened?.takeIf { it.startsWith(id) }?.let { r.row.name + it.removePrefix(id) } to back, pager = r.pager, whose = r.source.name,
                onAll = { nav.push(Screen.Listing(r.row.name, r.source.name, r.pager)) }) { open(it, id + it.key) }
        }
    }
    if (mine.busy && mine.some) item(key = " more rows") { Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(14.dp)) { repeat(if (wide) 7 else 3) { Bone(Modifier.size(cardW, cardW * 1.5f), 10.dp) } } }
}

// ---- Stremio add-ons' catalogs ----

private val shownGenres = (genres.keys + animeGenres).associateBy { Labels.plain(it) }
private val alsoCalled = mapOf(
    "science fiction" to "Sci-Fi", "sci fi" to "Sci-Fi", "scifi" to "Sci-Fi", "sci-fi & fantasy" to "Sci-Fi", "sci-fi and fantasy" to "Sci-Fi", "action & adventure" to "Action", "action and adventure" to "Action", "war & politics" to "War", "war and politics" to "War",
    "sport" to "Sports", "reality-tv" to "Reality", "reality tv" to "Reality", "historical" to "History", "documentaries" to "Documentary", "children" to "Kids", "musical" to "Music", "suspense" to "Mystery", "biography" to "Biography", "news" to "News",
)
/** What an add-on's own word for a genre is among the filters: a genre, or a year (many list years as genres, Cinemeta's New); null for anything else, which isn't offered. */
fun askedAs(option: String): String? { val p = Labels.plain(option); return if (p.length == 4 && p.toIntOrNull() in 1900..2100) p else shownGenres[p] ?: alsoCalled[p] }
fun isYear(asked: String) = asked.toIntOrNull() != null
/** One of [askedAs], as it is shown. */
fun askedShown(asked: String) = if (isYear(asked)) asked else if (Labels.plain(asked) in shownGenres) tr(asked) else said(asked)
/** [this] with the genre or year [asked] by the word its catalog has for it; null where it has none. */
fun AddonRow.asking(options: List<String>, asked: String): AddonRow? = options.firstOrNull { Labels.plain(it) == Labels.plain(asked) }.let { it ?: options.firstOrNull { o -> askedAs(o) == asked } }?.let { copy(genre = it, key = "$key|$it") }
/** The add-ons' filters, of [words] their catalogs list: Genre, and Year where some list years. One of the two at a time: a catalog answers only one. */
fun addonFilters(words: List<String>, now: String?, set: (String?) -> Unit): List<FilterGroup> {
    fun group(name: String, any: String, all: List<String>) = if (all.isEmpty()) null
        else FilterGroup(name, listOf<Pair<String, () -> Unit>>(any to { set(null) }) + all.map { w -> askedShown(w) to { set(w) } }, all.indexOf(now) + 1)
    val (years, kinds) = words.partition(::isYear)
    return listOfNotNull(group(tr("Genre"), tr("All"), kinds.sortedBy { askedShown(it) }), group(tr("Year"), tr("Any"), years.sortedDescending()))
}
