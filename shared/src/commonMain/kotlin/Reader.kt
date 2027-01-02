package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import androidx.compose.ui.graphics.FilterQuality
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.maxBitmapSize
import coil3.size.Scale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.nestedscroll.nestedScroll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A manga's chapter: a long strip, or page by page (right to left for manga read that way). A tap shows and hides
 * what is over it; on a page, the sides turn it. Where it is goes to Keep watching as pages read of pages.
 */
@Composable
fun ReaderScreen(r: Screen.Read, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current
    val chapter = r.chapters[r.index]
    // Kept for whom it was opened by: a private space that locks under it (the app put away, or closed) had its chapter in the profile's Keep watching.
    remember(r) { if (r.whose == null) r.whose = store.whose }
    // Chapters come to by scrolling up into them from the one after, by their address, and whether they were read: only looked
    // back at. Nothing is kept of them (read stays read, the place stays where it was), unless one not read yet is gone up to its start.
    val looked = remember(r) { mutableStateMapOf<String, Boolean>() }
    fun left(e: Episode, at: Long, of: Long, within: Float) = if (r.preview || e.data in looked) Unit else store.keepsFor(r.whose, r.title.key + "|" + e.id) { store.watched(r.title, e, at, of, within) }
    fun opened() { if (!r.preview && chapter.data !in looked) store.keepsFor(r.whose, "open|" + r.title.key) { store.opened(r.title, chapter) } }
    val look = store.prefs.reader
    // From Keep watching only the chapter is known: the rest come with the title.
    LaunchedEffect(r) {
        if (!r.partial) return@LaunchedEffect
        val d = try { store.details(r.title) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: return@LaunchedEffect
        val at = d.episodes.indexOfFirst { it.data == chapter.data }.takeIf { it >= 0 } ?: sameAddress(d.episodes, chapter.data)?.let(d.episodes::indexOf) ?: d.episodes.indexOfFirst { it.number != null && it.number == chapter.number }
        // Where its chapters are from more than one group, it goes on with this one's.
        if (at >= 0) { val e = d.episodes[at]; val line = if (e.dub == null) d.episodes else d.episodes.filter { it.dub == e.dub }; r.chapters = line; r.index = line.indexOf(e) }
    }
    // What each chapter in the strip has, by its address: one, but where the strip joins the next and the one before to it ([ReaderLook.flow]).
    val strung = remember(r) { HashMap<String, ChapterHeld>() }
    val own = remember(chapter.data) { strung[chapter.data] ?: ChapterHeld() }
    var pages by own::pages
    var error by remember(chapter.data) { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(chapter.data, attempt) {
        error = null
        // Come to down the strip: here already.
        if (own.pages != null) { opened(); return@LaunchedEffect }
        try { pages = store.mangaPages(r.title, chapter); opened() }
        catch (e: CancellationException) { throw e } catch (t: Throwable) { error = t.message ?: tr("This chapter could not be opened") }
    }
    val opening = remember(r) { r.chapters[r.index].data }
    // A chapter gone back to (Back to): opened at its page and how far down it, not at its start.
    var landing by remember(r) { mutableStateOf<Spot?>(null) }
    val land = landing?.takeIf { it.data == chapter.data }
    val start = land?.page ?: if (chapter.data == opening) (r.startPage - 1).coerceAtLeast(0) else 0
    var at by remember(chapter.data) { mutableIntStateOf(start) }
    // How far down that page (0 to 1), for one taller than the screen: Continue reading comes back to it.
    val startWithin = land?.within ?: if (chapter.data == opening) r.startWithin.coerceIn(0f, 1f) else 0f
    var within by remember(chapter.data) { mutableFloatStateOf(startWithin) }
    fun onAt(page: Int, down: Float) { at = page; within = down }
    // Kept where it is, as a bookmark: the key is lit where one is at this page; the bar marks this chapter's.
    fun here() = Bookmark(r.title, chapter.data, chapter.name, chapter.season, chapter.number, page = at, within = within)
    val kept = store.bookmarks(r.title).map { it.second }.filter { it.data == chapter.data }
    val keptHere = store.space == null && kept.any { it.page == at }
    var shown by remember { mutableStateOf(true) }
    val next = r.chapters.getOrNull(r.index + 1); val before = r.chapters.getOrNull(r.index - 1)
    // The chapters one after another in the strip, the one read among them; empty, that one alone. Gone to another way, it begins again with it.
    var line by remember(r) { mutableStateOf<List<Episode>>(emptyList()) }
    fun go(to: Int, spot: Spot? = null) { if (to in r.chapters.indices) { line = emptyList(); strung.clear(); looked.clear(); landing = spot; r.index = to; shown = false } }
    // The chapter past the strip's end (1) or its start (-1): of all in it, whichever is being read. -1 where that isn't known.
    fun beyond(way: Int): Int { val end = (if (way > 0) line.lastOrNull() else line.firstOrNull()) ?: return r.index + way; return r.chapters.indexOfFirst { it.data == end.data }.let { if (it < 0) -1 else it + way } }
    // A page or a chapter gone to straight, and where it was read before the first of such jumps: Back to goes there.
    var jump by remember(chapter.data) { mutableStateOf<Spot?>(null) }
    var back by remember(r) { mutableStateOf<Spot?>(null) }
    fun leave() { if (back == null) back = Spot(chapter.data, at, within) }
    fun toPage(p: Int) { if (p == at) return; leave(); jump = Spot(chapter.data, p, 0f); onAt(p, 0f) }
    fun toChapter(i: Int) { if (i == r.index) return; leave(); go(i); shown = true }
    // Any chapter, found by its number or name where there are many.
    fun chapters() { nav.sheet = Sheet(tr("Chapters"), null, r.chapters.mapIndexed { i, c -> c.label to { toChapter(i) } }, r.index, find = if (r.chapters.size > 12) tr("Search chapters") else null) }
    fun goBack() {
        val b = back ?: return
        back = null
        if (b.data == chapter.data) { jump = b; onAt(b.page, b.within) }
        else r.chapters.indexOfFirst { it.data == b.data }.takeIf { it >= 0 }?.let { go(it, b) }
    }
    // The page the bar is held at, before it is let go.
    val held = remember { mutableStateOf<Int?>(null) }
    // Pages read, of pages: the last one finishes the chapter.
    val count = pages?.size ?: 0
    LaunchedEffect(chapter.data, count) { if (count > 0) snapshotFlow { at to within }.collectLatest { (p, w) -> delay(800); left(chapter, (p + 1).toLong(), count.toLong(), w) } }
    // Left before that moment's wait was over: where it is now, as the chapter or the reader closes.
    DisposableEffect(chapter.data, count) { onDispose { if (count > 0) left(chapter, (at + 1).toLong(), count.toLong(), within) } }
    // AniList, MyAnimeList and MangaBaka: reading as a chapter opens, its number once its last page is reached.
    val told = remember(chapter.data) { mutableStateOf(false) }
    LaunchedEffect(chapter.data, count, r.preview, chapter.data in looked) {
        if (r.preview || chapter.data in looked) return@LaunchedEffect
        val n = chapter.number ?: MangaParts.numberIn(chapter.name)?.takeIf { it == kotlin.math.floor(it) }?.toInt() ?: return@LaunchedEffect
        if (count == 0 || !store.trackers.any) return@LaunchedEffect
        val w = readAs(r.title, n)
        store.trackers.now(w, "start", 0f)
        snapshotFlow { at }.collect { p -> if (!told.value && p >= count - 1) { told.value = true; store.trackers.owe("m|" + r.title.key + "|" + chapter.data.hashCode(), w, true, 1f) } }
    }
    // Read to its end and on into the next down the strip: finished, however fast its last page went by.
    fun finished(e: Episode, of: Int) {
        if (r.preview || of == 0 || e.data in looked) return
        left(e, of.toLong(), of.toLong(), 1f)
        if (e.data == chapter.data && told.value || !store.trackers.any) return
        if (e.data == chapter.data) told.value = true
        val n = e.number ?: MangaParts.numberIn(e.name)?.takeIf { it == kotlin.math.floor(it) }?.toInt() ?: return
        store.trackers.owe("m|" + r.title.key + "|" + e.data.hashCode(), readAs(r.title, n), true, 1f)
    }
    // Shown on Discord, where it runs beside the app: from when the reader opened, a chapter at a time.
    if (store.platform.tellsDiscord) {
        val since = remember { store.platform.now() }
        DisposableEffect(chapter.data, store.prefs.discord) {
            store.platform.showing(if (store.prefs.discord && !store.adult) reading(r.title, chapter, since) else null)
            onDispose { store.platform.showing(null) }
        }
    }
    // The system's bars hidden (as chosen), the screen kept on and as bright as chosen: given back as the reader closes.
    DisposableEffect(look.fullScreen) { store.platform.fullScreen(look.fullScreen); onDispose { store.platform.fullScreen(false) } }
    DisposableEffect(look.awake) { store.platform.keepAwake(look.awake); onDispose { store.platform.keepAwake(false) } }
    var dim by remember { mutableFloatStateOf(0f) }
    DisposableEffect(look.light) {
        val set = store.platform.brightness(if (look.light < 0) null else look.light / 100f)
        // Where the app can't set the screen's (a computer's), the pages are darkened instead.
        dim = if (look.light < 0 || set) 0f else (1f - look.light / 100f).coerceAtMost(.85f)
        onDispose { store.platform.brightness(null) }
    }
    // Translated as read, where the person asked (and this device reads words off pictures): into which language.
    val asked = if (store.prefs.mangaTranslate && store.platform.readsPictures) translateTarget(store.prefs) else null
    // By whom: Google, or the person's own AI (another chosen, the pages are asked for again, as it translates them).
    val by = ownAiOf(store.prefs, store.saved.keys)
    val spoken = store.source(r.title.source)?.lang
    // Their words read online by Google Lens, where the person chose it and this device can send the pictures.
    val online = store.prefs.pagesOnline && store.platform.readsOnline
    // Already in that language (Team X's Arabic, read in Arabic): nothing to translate. In one this device can't read
    // (Arabic on Android): only online, offered, where each page failed (Discord, 2026-12-15).
    val already = asked != null && sameLanguage(spoken, asked)
    val unreadable = asked != null && !already && !online && !store.platform.readsWordsIn(spoken)
    val into = asked.takeIf { !already && !unreadable }
    LaunchedEffect(already, unreadable) {
        if (already) store.notice = tr("These pages are already in {1}", translateLanguages[asked] ?: asked.orEmpty())
        else if (unreadable) offerLens(store, nav)
    }
    // Pictures as files, the ones ahead asked for first: each shown as it comes, its translation drawn over it as it comes.
    val files = own.files
    // Going on down the strip, what is known of the pages stays with them: those of the chapter before are still in sight.
    val stays: Any = if (line.isEmpty() && !look.flow) chapter.data else r
    // What each page says in [into], by its file ([lettered]); the pages still being translated, by their file.
    val letters = remember(stays, into, by, online) { mutableStateMapOf<String, Lettered>() }
    val translating = remember(stays, into, by, online) { mutableStateMapOf<String, Boolean>() }
    // Another language or chapter chosen: what was being translated for the last one let go.
    val translations = remember(stays, into, by, online) { kotlinx.coroutines.SupervisorJob() }
    DisposableEffect(translations) { onDispose { translations.cancel() } }
    var untranslated by remember(stays, into, by, online) { mutableStateOf(false) }
    // Each page's width over its height, once drawn: a page that comes back into sight keeps its room, so the strip
    // doesn't jump under the finger as one scrolls back up.
    val shapes = remember(stays) { mutableStateMapOf<String, Float>() }
    // Each page's own width and height, as its file is: [shapes] has what is left of it once its margins are cut.
    val sizes = remember(stays) { mutableStateMapOf<String, Pair<Int, Int>>() }
    val failed = own.failed
    val room = remember(stays) { Semaphore(3) }
    val scope = rememberCoroutineScope()
    // Each page's translation, once its picture is here: shown a band at a time as it comes (a long page's top first).
    fun translate(f: String) {
        val to = into ?: return
        if (translating.containsKey(f) || letters.containsKey(f)) return
        translating[f] = true
        scope.launch(translations) {
            try {
                var t = translatePage(store.platform, f, to, spoken, online) { letters[f] = it }
                if (t != null) letters[f] = t
                else if (!untranslated) { untranslated = true; store.notice = tr("Some pages couldn't be translated") }
                // Read roughly (a Mac's careful reading being readied as the app opens): shown meanwhile, "Translating…" still
                // said, and read again carefully once it can be.
                while (t?.rough == true) {
                    store.platform.carefulReading(f, spoken)
                    // The rough one kept in sight till the careful one is whole: no band of it taking the page's place.
                    t = translatePage(store.platform, f, to, spoken, online) {} ?: break
                    letters[f] = t
                }
            } finally { translating.remove(f) }
        }
    }
    fun want(c: ChapterHeld, i: Int, /** Asked for only to be looked at on the bar: not translated unless it is come to. */ peek: Boolean = false) {
        val p = c.pages?.getOrNull(i) ?: return; val files = c.files; val failed = c.failed; val peeked = c.peeked
        if (!peek) peeked -= i else if (!files.containsKey(i)) peeked += i
        // Its file gone from under it (an engine's that gave one still coming): fetched again, not left a blank page.
        files[i]?.takeIf { it.isNotEmpty() && !store.platform.fileThere(it) }?.let { files.remove(i) }
        if (!peek) files[i]?.takeIf { it.isNotEmpty() }?.let { translate(it) }
        if (files.containsKey(i)) return
        failed.remove(i); files[i] = ""
        scope.launch {
            try {
                val f = room.withPermit { store.mangaImage(r.title, p) }
                // Its shape read from its file as it comes, before it is drawn: it comes into sight as tall as it is, not a
                // guess that grows under the finger once its picture is read (the long strip jumped as it was scrolled).
                if (f !in sizes) pageDims(f)?.let { (w, h) -> if (w > 0 && h > 0) { sizes[f] = w to h; if (f !in shapes) shapes[f] = w.toFloat() / h } }
                files[i] = f
                if (i !in peeked) translate(f)
            }
            catch (e: CancellationException) { if (files[i].isNullOrEmpty()) files.remove(i); throw e } catch (t: Throwable) { files.remove(i); failed[i] = t.message ?: tr("This page could not be loaded") }
        }
    }
    fun want(i: Int, peek: Boolean = false) = want(own, i, peek)
    // Translation turned on or off: the pages in sight asked for again, as they are now to be.
    LaunchedEffect(pages, at, into, by, online) { if (pages != null) for (i in (at - 1).coerceAtLeast(0) until at + 5) want(i) }
    // Near the chapter's end, the next one's pages translated ahead, kept beside them: shown at once as it opens.
    LaunchedEffect(pages, at >= (pages?.size ?: 0) - 3, into, by, online) {
        val to = into ?: return@LaunchedEffect; val nextOne = next ?: return@LaunchedEffect
        val all = pages ?: return@LaunchedEffect
        if (all.isEmpty() || at < all.size - 3) return@LaunchedEffect
        delay(1500)
        val ahead = runCatching { store.mangaPages(r.title, nextOne) }.getOrNull() ?: return@LaunchedEffect
        for (p in ahead) {
            val f = runCatching { room.withPermit { store.mangaImage(r.title, p) } }.getOrNull() ?: continue
            translatePage(store.platform, f, to, spoken, online)
        }
    }
    // Asked for: the whole chapter as it opens, from where it is read on, then those before.
    LaunchedEffect(pages, look.loadAll, into, by, online) { val all = pages; if (all != null && look.loadAll) for (i in (at until all.size) + (0 until at)) want(i) }
    // As the person chose for this title, else as its kind is read.
    val said = readingFor(store.known(r.title)?.tags.orEmpty(), store.source(r.title.source)?.lang)
    // The pages it opens at, which are fetched first: a chapter gone on with has none of its first ones.
    val firstOnes = remember(chapter.data, start, count) { val a = minOf(start - 1, count - 6).coerceAtLeast(0); a until minOf(count, a + 8) }
    // A webtoon's tall slices don't pair, and fitted to the window would be slivers: once the chapter's first pages
    // are here and most are that, it is read as the person chose, a long strip or one page at a time.
    val slices by remember(chapter.data, firstOnes) { derivedStateOf { webtoon(firstOnes.take(6).mapNotNull { i -> files[i]?.let { f -> sizes[f]?.let { (w, h) -> w.toFloat() / h } ?: shapes[f] } }) } }
    // Its source says manga or a comic, and its pages are a strip's ([StripsFound]): the pages are right.
    val looksFor = said != Reading.Strip && store.prefs.readingOf[r.title.key] == null && r.title.key !in StripsFound.titles
    if (looksFor) LaunchedEffect(chapter.data, firstOnes) {
        val finder = StripFinder(store.platform)
        snapshotFlow { slices to firstOnes.map { i -> files[i]?.takeIf { it.isNotEmpty() } } }.collect { (tall, here) ->
            if (tall || finder.strip(here) { sizes[it] }) StripsFound.titles[r.title.key] = true
        }
    }
    val guessed = if (r.title.key in StripsFound.titles) Reading.Strip else said
    val chosen = store.prefs.readingOf[r.title.key] ?: guessed
    // Read another way from here, or not straight on any more: the chapter it is at alone.
    LaunchedEffect(chosen, look.flow) { if (line.isNotEmpty() && (chosen != Reading.Strip && !look.stripWhenLong || !look.flow)) { line = emptyList(); strung.clear() } }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.take() }
    val keys = remember { mutableStateOf<((Key) -> Boolean)?>(null) }
    // A window wider than high, read page by page: two pages side by side, as an open book, unless one was chosen.
    var wide by remember { mutableStateOf(false) }
    // Slices read as a long strip, where the person asked for that, however the title is read otherwise.
    val mode = if (look.stripWhenLong && (slices || line.isNotEmpty())) Reading.Strip else chosen
    val two = mode != Reading.Strip && wide && store.prefs.twoPages && !slices && !look.panels
    // Straight on ([ReaderLook.flow]): near the end of the last chapter in the strip, the next is put after it, its first pages asked for.
    LaunchedEffect(chapter.data, look.flow, mode == Reading.Strip, count > 0 && at >= count - FLOW_AHEAD, next?.data) {
        val on = next ?: return@LaunchedEffect
        if (!look.flow || mode != Reading.Strip || count == 0 || at < count - FLOW_AHEAD || (line.lastOrNull() ?: chapter).data != chapter.data) return@LaunchedEffect
        val got = try { store.mangaPages(r.title, on) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        // Not to be had: the chapter ends as it always did, with its button and its pull.
        if (got.isNullOrEmpty()) return@LaunchedEffect
        val c = ChapterHeld().also { it.pages = got }
        strung[chapter.data] = own; strung[on.data] = c
        line = line.ifEmpty { listOf(chapter) } + on
        for (i in 0 until minOf(3, got.size)) want(c, i)
    }
    // And near the start of the first, the one before is put above it (Lims, Discord), once what is in sight is here: its last
    // pages first, as they are what is scrolled up to, translated only once they are come to.
    LaunchedEffect(chapter.data, look.flow, mode == Reading.Strip, count > 0 && at < FLOW_AHEAD, before?.data) {
        val up = before ?: return@LaunchedEffect
        if (!look.flow || mode != Reading.Strip || count == 0 || at >= FLOW_AHEAD || up.data in strung || (line.firstOrNull() ?: chapter).data != chapter.data) return@LaunchedEffect
        snapshotFlow { (at until minOf(at + 2, count)).all { !own.files[it].isNullOrEmpty() || own.failed[it] != null } }.first { it }
        delay(300)
        val got = try { store.mangaPages(r.title, up) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        // Not to be had: pulled for, as ever.
        if (got.isNullOrEmpty()) return@LaunchedEffect
        val c = ChapterHeld().also { it.pages = got }
        strung[chapter.data] = own; strung[up.data] = c
        line = listOf(up) + line.ifEmpty { listOf(chapter) }
        for (i in got.lastIndex downTo maxOf(0, got.size - 2)) want(c, i, peek = true)
    }
    // Where the strip is: in this chapter, or gone on into another of its line.
    fun onStrip(data: String, page: Int, down: Float) {
        if (data == chapter.data) {
            // Gone up to its start, not read before: read from here as any other.
            if (page == 0 && down < .5f && looked[data] == false) looked.remove(data)
            onAt(page, down); return
        }
        val to = r.chapters.indexOfFirst { it.data == data }; val was = line.indexOfFirst { it.data == chapter.data }; val now = line.indexOfFirst { it.data == data }
        if (to < 0 || was < 0 || now < 0) return
        // Gone there already, not yet drawn anew.
        if (r.index == to) { landing = Spot(data, page, down); return }
        if (now > was) { if (count > 0) onAt(count - 1, 1f); for (e in line.subList(was, now)) finished(e, strung[e.data]?.pages?.size ?: 0) }
        else r.chapters[to].let { looked[data] = (store.marks(r.title)[it.id] ?: 0f) >= 1f }
        landing = Spot(data, page, down); r.index = to
    }
    // A strip, one page or two: changed to another while reading (chosen, or found to be slices), it goes on from the
    // page it is at, and how far down it; opened, from where the chapter was left.
    val layout = when { mode == Reading.Strip -> 0; two -> 2; else -> 1 }
    val from = remember(chapter.data, layout) { Spot(chapter.data, at, within) }
    // A page gone to before the change isn't gone to again by the new one.
    val jumped = remember(chapter.data, layout) { jump }
    val goTo = jump.takeIf { it !== jumped }
    // The settings over the pages, and scrolling by itself (for now, not kept).
    var panel by remember { mutableStateOf(false) }
    var auto by remember { mutableStateOf(false) }
    // Pulled on past the end of the pages, or before the first: the chapter after, or the one before.
    val density = LocalDensity.current
    val pull = remember(mode, two) {
        ChapterPull(mode == Reading.Strip, mode == Reading.Right, with(density) { 110.dp.toPx() }, { way -> store.prefs.reader.pull && r.chapters.getOrNull(beyond(way)) != null }) { way -> go(beyond(way)) }
    }
    // Moving on puts the bars away, as in the novel reader (Du5ht, Discord): a finger's drag, a wheel, a key or a tap that turns.
    // Not what moves by itself (the page bar's choice, coming back to a place, scrolling by itself), nor while the panel is open.
    fun moving() { if (!panel) shown = false }
    val drags = remember { object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): Offset {
            if (available != Offset.Zero && source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) moving()
            return Offset.Zero
        }
    } }
    // A wheel's pull isn't let go of: forgotten once it rests.
    LaunchedEffect(pull.far) { if (pull.far != 0f && !pull.held) { delay(700); pull.far = 0f } }
    val ground = groundOf(look.ground, Ink.base); val ink = inkOn(ground)
    val crops = remember { mutableStateMapOf<String, Crop>() }
    val pageLook = remember(ground, look.filter, look.crop) { PageLook(ground, ink, filterOf(look.filter), look.crop, crops, if (look.filter == PageFilter.Invert) Color.Black else Color.White) }
    // A remote's way onto the bars: OK shows them with the focus on them, its arrows going from key to key and OK pressing one;
    // Back hides them, and the arrows turn pages again.
    var topIn by remember { mutableStateOf(false) }; var bottomIn by remember { mutableStateOf(false) }
    val barFirst = remember { FocusRequester() }
    var toBar by remember { mutableIntStateOf(0) }
    LaunchedEffect(toBar) { if (toBar > 0 && shown) barFirst.take() }
    LaunchedEffect(shown) { if (!shown && store.platform.keyed) focus.take() }
    Box(Modifier.fillMaxSize().background(ground).drawWithContent { drawContent(); if (dim > 0f) drawRect(Color.Black.copy(alpha = dim)) }
        .onSizeChanged { wide = it.width > it.height }.focusRequester(focus).focusable().onPreviewKeyEvent { k ->
        // The panel's own keys, while it is open.
        if (panel) return@onPreviewKeyEvent false
        // B, on a keyboard: a bookmark here, or taken away; from the bars too.
        if (k.key == Key.B) { if (k.type == KeyEventType.KeyDown && count > 0) markHere(store, nav, here(), files[at]); return@onPreviewKeyEvent true }
        if (shown && (topIn || bottomIn)) {
            if (k.key != Key.Back && k.key != Key.Escape) return@onPreviewKeyEvent false
            // A page held on the bar is let go of first.
            if (k.type == KeyEventType.KeyDown) { if (held.value != null) held.value = null else shown = false }
            return@onPreviewKeyEvent true
        }
        // Volume keys turn pages where the person asked: down the next, up the one before (or the other way round).
        if (k.key == Key.VolumeUp || k.key == Key.VolumeDown) {
            if (!look.volumeKeys || !store.platform.volumeKeys) return@onPreviewKeyEvent false
            if (k.type == KeyEventType.KeyDown && keys.value?.invoke(if ((k.key == Key.VolumeDown) != look.volumeInverted) Key.DirectionDown else Key.DirectionUp) == true) moving()
            return@onPreviewKeyEvent true
        }
        if (k.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        // A remote's menu key: the settings, as its arrows turn pages.
        if (k.key == Key.Menu) { panel = true; return@onPreviewKeyEvent true }
        if (k.isOk) { shown = !shown; if (shown && store.platform.keyed) toBar++; true } else (keys.value?.invoke(k.key) == true).also { if (it) moving() }
    }) {
        val list = pages
        val stop = { auto = false }
        CompositionLocalProvider(LocalPageLook provides pageLook, LocalLettered provides letters) {
            Box(Modifier.fillMaxSize().nestedScroll(drags).nestedScroll(pull).pointerInput(pull) { awaitPointerEventScope { while (true) { pull.held = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed } } } }
                .tinted(look.tint, look.tintStrength).padding(bottom = look.clock.room())) {
                when {
                    error != null -> Column(Modifier.align(Alignment.Center).padding(32.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                        Txt(error!!, type.body.copy(color = ink), maxLines = 4)
                        SiteButton(error, r.title.source, r.title) { attempt++ }
                        Button(tr("Try again"), null, if (wantsSite(error)) Look.Plain else Look.Primary) { attempt++ }
                    }
                    list == null -> Busy(Modifier.align(Alignment.Center))
                    list.isEmpty() -> Txt(tr("This chapter has no pages"), type.body.copy(color = ink), Modifier.align(Alignment.Center))
                    // Not ::onStrip: one function reference is another's equal whatever chapter it was made in, and the page read stayed the first one's.
                    mode == Reading.Strip -> Strip(line.mapNotNull { e -> strung[e.data]?.let { StripPart(e, it) } }.ifEmpty { listOf(StripPart(chapter, own)) }, from.page, from.within, goTo, { c, i -> want(c, i) }, r.chapters.getOrNull(beyond(1)), shapes, { d, p, w -> onStrip(d, p, w) }, keys, auto, look.speed, look.width, look.tapZones, stop, ::moving, { shown = !shown }) { go(beyond(1)) }
                    two -> Physical { Spreads(list, from.page, goTo, mode == Reading.Right, files, failed, { want(it) }, next, shapes, ::onAt, keys, auto, look.speed, look.tapZones, stop, ::moving, { shown = !shown }) { next?.let { go(r.index + 1) } } }
                    else -> Physical { Paged(list, from.page, from.within, goTo, mode == Reading.Right, look.fit, files, failed, { want(it) }, next, shapes, ::onAt, keys, auto, look.speed, look.tapZones, stop, ::moving, { shown = !shown }) { next?.let { go(r.index + 1) } } }
                }
            }
        }
        // The time and the battery, the page's number between them: under the pages, or over them.
        ReadingFoot(look.clock, ink, look.tint.over(ground, look.tintStrength), said = !shown && !panel, Modifier.align(Alignment.BottomCenter),
            strip = Modifier.pointerInput(Unit) { detectTapGestures { shown = !shown } }) { if (look.pageNumber && count > 0) "${minOf(at + 1, count)} / $count" else null }
        // How far it is pulled, and where to: lit once letting go will go there.
        if (pull.far != 0f) {
            val way = if (pull.far > 0) 1 else -1
            val at = if (mode != Reading.Strip) Alignment.Center else if (way > 0) Alignment.BottomCenter else Alignment.TopCenter
            Row(Modifier.align(at).clearOfTop().navigationBarsPadding().padding(vertical = 28.dp).then(if (pull.ready) Modifier.background(Ink.pandan, RoundedCornerShape(20.dp)) else Modifier.smokeGlass(RoundedCornerShape(20.dp), Color(0xE6000000), CARD_VEIL))
                .padding(horizontal = 16.dp, vertical = 9.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                val c = if (pull.ready) Ink.on else Color.White
                Icon(if (way > 0) Icons.next else Icons.previous, 16.dp, c)
                Txt(if (way > 0) tr("Next chapter") else tr("Chapter before"), type.small.copy(color = c))
            }
        }
        // The page in sight still being translated: said, as it is shown as it is meanwhile.
        if (files[at]?.let { translating[it] } == true && error == null) Row(Modifier.align(Alignment.TopCenter).then(if (shown) Modifier.padding(top = 76.dp) else Modifier).clearOfTop().padding(top = 10.dp)
            .smokeGlass(RoundedCornerShape(20.dp), Color(0xE6000000), CARD_VEIL).padding(start = 8.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Busy(Modifier.size(28.dp, 16.dp), width = 28.dp, blob = 16.dp)
            Txt(tr("Translating…"), type.small.copy(color = Color.White))
        }
        // Where it is, while the bars are hidden.
        if (!shown && !panel && look.pageNumber && !look.clock.on && count > 0) Txt("${minOf(at + 1, count)} / $count", type.small.copy(color = Color.White),
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 6.dp).smokeGlass(RoundedCornerShape(10.dp), Color(0x99000000)).padding(horizontal = 10.dp, vertical = 3.dp))
        if (shown) {
            Column(Modifier.fillMaxWidth().onFocusChanged { topIn = it.hasFocus }) {
            Row(Modifier.fillMaxWidth().smokeGlass(RectangleShape, Color(0xCC000000), CARD_VEIL, rim = false).clearOfTop().padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                BackKey(nav)
                // The chapter's name opens the list of them, to go to any.
                Box(Modifier.weight(1f)) { Row(Modifier.focusRequester(barFirst).pressable(10.dp) {
                    chapters()
                }.padding(horizontal = 6.dp, vertical = 2.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f, fill = false)) {
                        Txt(r.title.name, type.label.copy(color = Color.White))
                        Txt(chapter.label, type.small.copy(color = Color.White.copy(alpha = .7f)))
                    }
                    if (r.chapters.size > 1) Icon(Icons.down, 18.dp, Color.White.copy(alpha = .7f))
                } }
                // A bookmark at this page (lit where there is one), or taken away.
                if (count > 0) PlayerKey(Icons.bookmark, if (keptHere) tr("Remove bookmark") else tr("Bookmark"), 40, if (keptHere) Ink.glow else Color.White) { markHere(store, nav, here(), files[at]) }
                // Translated as read (lit while it is), where this device reads words off pictures.
                if (store.platform.readsPictures) PlayerKey(PlayerIcons.translate, tr("Translate"), 40, if (store.prefs.mangaTranslate) Ink.glow else Color.White) { turnTranslate(store, nav, true) }
                // The chapter's (or the title's) own page on the source's site, where its comments are.
                // In the app's own browser too (Mihon's Open in WebView): a check passed there counts for the source, and what failed is asked for again.
                PlayerKey(Icons.globe, tr("Open the site"), 40, Color.White) { openOnSite(store, nav, scope, r.title, chapter) { if (error != null || pages == null) attempt++ else failed.keys.toList().forEach { failed.remove(it); want(it) } } }
            }
            if (r.preview) ReaderPreview(r.title, chapter, nav, { if (store.platform.keyed) toBar++ }) { r.preview = false; opened(); if (count > 0) left(chapter, (at + 1).toLong(), count.toLong(), within) }
            }
            // Back to and the keys alike: a remote's OK presses what it is on.
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onFocusChanged { bottomIn = it.hasFocus }) {
                back?.let { b ->
                    val other = b.data != chapter.data
                    val label = r.chapters.firstOrNull { it.data == b.data }?.label
                    Row(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp).pressable(20.dp) { goBack(); if (store.platform.keyed) toBar++ }
                        .smokeGlass(RoundedCornerShape(20.dp), Color(0xE6000000), CARD_VEIL).padding(start = 12.dp, end = 16.dp, top = 9.dp, bottom = 9.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Icon(Icons.back, 16.dp, Ink.glow)
                        Txt(if (other && label != null) tr("Back to {1}, page {2}", label, b.page + 1) else tr("Back to page {1}", b.page + 1), type.small.copy(color = Color.White))
                    }
                }
                Column(Modifier.fillMaxWidth().smokeGlass(RectangleShape, Color(0xCC000000), CARD_VEIL, rim = false).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(2.dp)) {
                    // Dragged or tapped along, it goes to that page; for manga read from the right, it fills from the right.
                    if (count > 1) PageBar(at, count, mode == Reading.Right, held, kept.map { it.page }, tr("Go to page"), Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        cardWide = 164.dp, card = { p -> PageCard(p, count, files[p], failed[p] != null, pageLook.filter) { want(p, peek = true) } }, go = ::toPage)
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                PlayerKey(Icons.previous, tr("Chapter before"), 40, if (before != null) Color.White else Color.White.copy(alpha = .3f)) { go(r.index - 1) }
                // Pressed, the pages as a list: a remote's way to go to one.
                Box(Modifier.weight(1f)) {
                    if (count > 0) Txt(tr("Page {1} of {2}", minOf((held.value ?: at) + 1, count), count), type.label.copy(color = Color.White), Modifier.pressable(10.dp) {
                        nav.sheet = Sheet(tr("Go to page"), null, (0 until count).map { p -> tr("Page {1}", p + 1) to { toPage(p) } }, at.coerceAtMost(count - 1))
                    }.padding(horizontal = 6.dp, vertical = 4.dp))
                }
                // Scrolling by itself, at hand: started here (the bars hiding, as from Reader settings), stopped here.
                if (count > 0) PlayerKey(if (auto) Icons.pause else Icons.play, if (auto) tr("Stop scrolling") else tr("Scroll by itself"), 40, Color.White) { auto = !auto; if (auto) shown = false }
                // How pages are read (this title's way, two side by side, how they look): its own panel.
                PlayerKey(Icons.settings, tr("Reader settings"), 40, Color.White) { panel = true }
                PlayerKey(Icons.next, tr("Next chapter"), 40, if (next != null) Color.White else Color.White.copy(alpha = .3f)) { go(r.index + 1) }
                    }
                }
            }
        }
        if (panel) ReaderPanel(r, nav, guessed, mode, wide, slices, auto, { auto = it; if (it) { panel = false; shown = false } }) { panel = false; scope.launch { focus.take() } }
    }
}

/**
 * The source's own page: the chapter's, or the title's. Where this device has a browser of the app's own, the chapter's can
 * open there (Mihon's Open in WebView, Lims on Discord): a check met mid-chapter is passed there for the source, and once it
 * is closed [again] asks for what failed. Else in the device's browser, or a code to scan where there is none.
 */
private fun openOnSite(store: Store, nav: Nav, scope: kotlinx.coroutines.CoroutineScope, t: Title, chapter: Episode?, again: () -> Unit = {}) {
    fun open(e: Episode?) = scope.launch {
        // A chapter whose address the extension doesn't give: the title's page, where the chapters are.
        val url = (if (e != null) store.mangaWeb(t, e) else null) ?: store.mangaWeb(t, null)
        if (url == null) store.notice = tr("Its source doesn't give its address") else nav.open(store, t.name, url)
    }
    if (chapter == null) { open(null); return }
    if (store.platform.visits && store.source(t.source) != null) nav.sheet = Sheet(tr("Open the site"), tr("In the app, a check you pass there counts for the source too"), listOf(
        tr("This chapter in the app") to { scope.launch { when (store.visitChapter(t, chapter)) { true -> again(); null -> store.notice = tr("Its source doesn't give its address"); false -> {} } }; Unit },
        tr("This chapter in the browser") to { open(chapter); Unit },
        tr("The title's page") to { open(null); Unit },
    ))
    else nav.sheet = Sheet(tr("Open the site"), tr("On the source's own site, to read or write comments there"), listOf(tr("This chapter") to { open(chapter); Unit }, tr("The title's page") to { open(null); Unit }))
}

/** Pages lie as they are read ([Reading.Right] or not), whatever way the app's own language runs: in Arabic they slid one way and turned the other. */
@Composable
private fun Physical(content: @Composable () -> Unit) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

/** How many pages before a chapter's end the next is asked for, and how many from its start the one before, where the strip goes straight on. */
private const val FLOW_AHEAD = 5
/** How far on a lazy list surely finds the item in sight again by its key, once others are put before it. */
private const val KEYS_FOUND = 90

/** What the reader has of a chapter: its pages, their pictures as files, those that failed, and those asked for only to be looked at. */
@Stable
internal class ChapterHeld {
    var pages by mutableStateOf<List<MangaPage>?>(null)
    val files = mutableStateMapOf<Int, String>()
    val failed = mutableStateMapOf<Int, String>()
    val peeked = mutableSetOf<Int>()
}

/** A chapter in the strip. */
internal class StripPart(val chapter: Episode, val held: ChapterHeld) { val size get() = held.pages?.size ?: 0 }

/** Where each chapter's pages begin among the strip's items: after the first, each has a card before them ([ChapterJoin]). */
internal fun stripStarts(sizes: List<Int>): List<Int> { var at = 0; return sizes.mapIndexed { i, n -> if (i > 0) at++; at.also { at += n } } }

/** The chapter (its place in [starts]) whose pages are across [mid] of the strip; the card before a chapter's pages is still the one before's. */
internal fun stripChapter(items: List<StripItem>, mid: Int, starts: List<Int>): Int {
    val i = (items.lastOrNull { it.top <= mid } ?: items.firstOrNull())?.index ?: return 0
    return starts.indexOfLast { it <= i }.coerceAtLeast(0)
}

/** Something in the long strip, as it is laid out: a page, or (past the last) the chapter's end. */
internal class StripItem(val index: Int, val top: Int, val size: Int)

/**
 * The page read in a long strip whose window goes from [top] to [bottom], and how far down it (0 to 1) the window's middle
 * is: the page across that middle, but the last once it is in sight to its foot. A short last page (a group's banner) never
 * comes up to the middle, so its chapter stayed at "Page 3 of 4" and wasn't marked read (Du5ht, Discord, 2026-12-27). Not
 * while a page in sight isn't [settled]: guessed too short, it would have the end in sight before it is.
 */
internal fun stripPlace(items: List<StripItem>, top: Int, bottom: Int, pages: Int, settled: (Int) -> Boolean): Pair<Int, Float>? {
    val mid = (top + bottom) / 2
    val seen = items.filter { it.index < pages }
    val last = seen.lastOrNull()?.takeIf { it.index == pages - 1 && it.top + it.size <= bottom && seen.all { p -> settled(p.index) } }
    val item = last ?: seen.lastOrNull { it.top <= mid } ?: return if (items.isEmpty()) null else items.first().index.coerceAtMost(pages - 1) to 0f
    return item.index to ((mid - item.top).toFloat() / item.size.coerceAtLeast(1)).coerceIn(0f, 1f)
}

/** One under another, as webtoons are read. */
@Composable
private fun Strip(
    /** Its chapters, one after another: one, but where it goes straight on into the next and back into the one before. */ parts: List<StripPart>, start: Int, startWithin: Float, jump: Spot?, want: (ChapterHeld, Int) -> Unit, next: Episode?,
    shapes: MutableMap<String, Float>, /** The chapter it is in, the page and how far down it. */ onAt: (String, Int, Float) -> Unit, keys: MutableState<((Key) -> Boolean)?>, auto: Boolean, speed: Int, /** [ReaderLook.width]. */ width: Int, zones: TapZones, onAutoEnd: () -> Unit, onMove: () -> Unit, onTap: () -> Unit, onNext: () -> Unit,
) {
    val list = rememberLazyListState(start); val type = LocalType.current
    val strung by rememberUpdatedState(parts); val at by rememberUpdatedState(onAt)
    fun starts() = stripStarts(strung.map { it.size })
    // A chapter put above: what is in sight stays where it is, as the list finds its page again by its key, and a finger or a
    // fling goes on. It looks only about a hundred places on: past a longer chapter it is told where that page is now.
    val opened = remember { parts[0].chapter.data }; val top = remember { arrayOf(opened) }
    SideEffect {
        val k = parts.indexOfFirst { it.chapter.data == top[0] }; top[0] = parts[0].chapter.data
        if (k > 0) { val now = list.firstVisibleItemIndex + stripStarts(parts.map { it.size })[k]; if (now >= KEYS_FOUND) list.requestScrollToItem(now, list.firstVisibleItemScrollOffset) }
    }
    // Whether it is still going from a fling: a touch then only stops it, and is no tap.
    var flinging by remember { mutableStateOf(false) }
    val flings = androidx.compose.foundation.gestures.ScrollableDefaults.flingBehavior()
    val fling = remember(flings) {
        object : androidx.compose.foundation.gestures.FlingBehavior {
            override suspend fun androidx.compose.foundation.gestures.ScrollScope.performFling(initialVelocity: Float): Float {
                flinging = true
                try { return with(flings) { performFling(initialVelocity) } } finally { flinging = false }
            }
        }
    }
    // By itself: a little each frame, faster with the speed; a finger resting on it holds it until it is lifted. It stops at the chapter's end.
    val density = LocalDensity.current
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(auto, speed) {
        if (!auto) return@LaunchedEffect
        val perSecond = with(density) { (18 * speed).dp.toPx() }
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val by = perSecond * (now - last) / 1e9f; last = now
            if (held || list.isScrollInProgress) continue
            try { list.scrollBy(by) } catch (e: CancellationException) { if (!isActive) throw e }
            if (!list.canScrollForward) { onAutoEnd(); break }
        }
    }
    val scope = rememberCoroutineScope()
    // Gone to straight (a page chosen, Back to): its point there across the middle of the screen once it is drawn.
    var moved by remember { mutableStateOf(false) }
    suspend fun within(part: Int, page: Int, down: Float) {
        if (down <= 0f) return
        val held = strung.getOrNull(part)?.held ?: return
        withTimeoutOrNull(20_000) { snapshotFlow { held.files[page]?.takeIf { it.isNotEmpty() }?.let { shapes[it] } }.filterNotNull().first() } ?: return
        withFrameNanos { }
        val l = list.layoutInfo
        val item = l.visibleItemsInfo.firstOrNull { it.index == starts()[part] + page } ?: return
        // From where it is: a page near the end can't be brought to the top.
        list.scrollBy(item.offset + down * item.size - (l.viewportStartOffset + l.viewportEndOffset) / 2f)
    }
    LaunchedEffect(jump) {
        val j = jump ?: return@LaunchedEffect
        val part = strung.indexOfFirst { it.chapter.data == j.data }.takeIf { it >= 0 } ?: return@LaunchedEffect
        moved = true
        list.scrollToItem(starts()[part] + j.page)
        within(part, j.page, j.within)
    }
    // The page being read ([stripPlace]), and how far down it the middle of the screen is; nothing is said until the
    // strip has been moved, or where the whole chapter is in sight and there is nothing to move.
    LaunchedEffect(list) {
        // Tall as it will be: its picture's shape known, or it couldn't be had.
        fun settled(h: ChapterHeld, i: Int) = h.failed[i] != null || h.files[i]?.let { shapes[it] } != null
        fun place(): Triple<String, Int, Float>? = list.layoutInfo.let { l ->
            val items = l.visibleItemsInfo.map { StripItem(it.index, it.offset, it.size) }; val from = starts()
            val k = stripChapter(items, (l.viewportStartOffset + l.viewportEndOffset) / 2, from); val part = strung.getOrNull(k) ?: return null
            val its = items.filter { it.index >= from[k] && (k == strung.lastIndex || it.index < from[k] + part.size) }.map { StripItem(it.index - from[k], it.top, it.size) }
            stripPlace(its, l.viewportStartOffset, l.viewportEndOffset, part.size) { settled(part.held, it) }?.let { (p, w) -> Triple(part.chapter.data, p, w) }
        }
        snapshotFlow {
            list.isScrollInProgress || moved || !list.canScrollForward && !list.canScrollBackward && list.layoutInfo.totalItemsCount > 0 && strung.all { part -> (0 until part.size).all { settled(part.held, it) } }
        }.first { it }
        snapshotFlow { place() }.filterNotNull().collect { (c, p, w) -> at(c, p, w) }
    }
    // Back where it was left inside its page, once that page is drawn and so as tall as it will be: its point there
    // across the middle of the screen. Not if the strip was moved meanwhile.
    LaunchedEffect(list) {
        if (startWithin <= 0f) return@LaunchedEffect
        val held = strung.firstOrNull { it.chapter.data == opened }?.held ?: return@LaunchedEffect
        withTimeoutOrNull(20_000) { snapshotFlow { held.files[start]?.takeIf { it.isNotEmpty() }?.let { shapes[it] } }.filterNotNull().first() } ?: return@LaunchedEffect
        // Its chapter may have another above it by now.
        val part = strung.indexOfFirst { it.chapter.data == opened }.takeIf { it >= 0 } ?: return@LaunchedEffect
        if (moved || list.firstVisibleItemIndex != starts()[part] + start || list.firstVisibleItemScrollOffset != 0) return@LaunchedEffect
        within(part, start, startWithin)
    }
    // A page at the top of the screen, partly scrolled past, that changes height (still coming, then drawn): what is under
    // it kept where it is on the screen, not pushed down or pulled up all at once, as the strip jumped while scrolled.
    LaunchedEffect(list) {
        var was: Triple<Int, Int, Int>? = null
        snapshotFlow { list.layoutInfo.let { l -> l.visibleItemsInfo.firstOrNull()?.let { Triple(it.index, it.size, l.viewportEndOffset - l.viewportStartOffset) } } }.collect { now ->
            val before = was; was = now
            if (now == null || before == null || now.first != before.first || now.third != before.third || now.second == before.second) return@collect
            val o = list.firstVisibleItemScrollOffset
            if (o > 0) list.requestScrollToItem(now.first, (o + now.second - before.second).coerceAtLeast(0))
        }
    }
    // Pages not here yet are as tall as the chapter's others are (a webtoon's slices are mostly alike), not a guess of
    // their own that changes as each comes.
    val usual by remember { derivedStateOf { strung.last().held.let { h -> h.files.values.mapNotNull { shapes[it] } }.ifEmpty { strung[0].held.files.values.mapNotNull { shapes[it] } }.sorted().let { it.getOrNull(it.size / 2) } } }
    var height by remember { mutableIntStateOf(1000) }
    keys.value = { k ->
        val by = when (k) { Key.DirectionDown, Key.DirectionRight, Key.Spacebar, Key.PageDown -> .8f; Key.DirectionUp, Key.DirectionLeft, Key.PageUp -> -.8f; else -> 0f }
        if (by != 0f) scope.launch { list.animateScrollBy(by * height) }
        by != 0f
    }
    // A tap where the person chose goes a screen up or down, as the arrows do; elsewhere it shows the bars.
    // A finger (or a mouse's button) down anywhere on the strip, seen before the taps and drags take it: [held].
    Zoomed(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) { held = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed } } } },
        { x, y -> zones.at(x, y).let { if (it != 0) { onMove(); scope.launch { list.animateScrollBy(.8f * it * height) } } else onTap() } }, strip = true, stopping = { flinging }) { BoxWithConstraints(Modifier.fillMaxSize()) {
        val column = if (width < 0) maxWidth else if (width > 0) minOf(maxWidth, width.dp) else readingColumn(maxWidth, maxHeight)
        LazyColumn(Modifier.fillMaxSize().onSizeKnown { height = it }.scrollBar(list), list, horizontalAlignment = Alignment.CenterHorizontally, flingBehavior = fling) {
            parts.forEachIndexed { k, part -> val h = part.held
                if (k > 0) item(key = "name " + part.chapter.data) { ChapterJoin(parts[k - 1].chapter, part.chapter, Modifier.width(column)) }
                items(part.size, key = { "$it " + part.chapter.data }) { i -> LaunchedEffect(Unit) { want(h, i) }; PagePicture(h.files[i], h.failed[i], true, Modifier.width(column), shapes, guess = usual) { want(h, i) } }
            }
            item(key = "end") { ChapterEnd(next, onNext) }
        }
    } }
}

/**
 * How wide pages are read: a phone's whole width, but in a wide window a column as a book's or a webtoon's site has
 * it (nine tenths of the window's height, from 600 to 900), so a page isn't blown up to a blur and screens long.
 */
private fun readingColumn(width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp) =
    if (width <= height) width else minOf(width, (height * .9f).coerceIn(600.dp, 900.dp))

/** One at a time; [backwards] for manga read from the right. */
@Composable
private fun Paged(
    pages: List<MangaPage>, start: Int, startWithin: Float, jump: Spot?, backwards: Boolean, fit: PageFit, files: Map<Int, String>, failed: Map<Int, String>, want: (Int) -> Unit, next: Episode?,
    shapes: MutableMap<String, Float>, onAt: (Int, Float) -> Unit, keys: MutableState<((Key) -> Boolean)?>, auto: Boolean, speed: Int, zones: TapZones, onAutoEnd: () -> Unit, onMove: () -> Unit, onTap: () -> Unit, onNext: () -> Unit,
) {
    val pager = rememberPagerState(start) { pages.size + 1 }
    val ground = LocalPageLook.current.ground; val paper = LocalPageLook.current.paper
    val store = LocalStore.current; val density = LocalDensity.current
    // Curled, slid (as it is where graphics are light), or there at once.
    val way = store.prefs.reader.turn.here(store.light, PageTurn.Slide); val atOnce by rememberUpdatedState(way == PageTurn.None)
    // Panel by panel: each page whole, brought close to the panel read.
    val panels = store.prefs.reader.panels; val steps = remember(pages, backwards) { PanelSteps() }
    if (panels) LaunchedEffect(pager, steps) { snapshotFlow { pager.settledPage }.collect { steps.settled(it) } }
    val scope = rememberCoroutineScope()
    // Each page as wide as the screen: one taller than it scrolls down before the next is turned to.
    val scrolls = remember { mutableStateMapOf<Int, ScrollState>() }
    // How far down a page it is scrolled, 0 to 1 (0 for one that doesn't scroll).
    fun down(s: ScrollState?) = if (s == null || s.maxValue <= 0) 0f else (s.value.toFloat() / s.maxValue).coerceIn(0f, 1f)
    // The first page is where it was left, scrolled down there once it is drawn: what is said waits for that.
    var placed by remember { mutableStateOf(startWithin <= 0f) }
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage.let { p -> if (!placed && p == start) null else p.coerceAtMost(pages.lastIndex) to down(scrolls[p]) } }
            .filterNotNull().drop(if (placed) 1 else 0).collect { (p, w) -> onAt(p, w) }
    }
    // Gone to straight (a page chosen, Back to): turned to at once, scrolled down it as far as it was.
    LaunchedEffect(jump) {
        val j = jump ?: return@LaunchedEffect
        placed = true
        pager.scrollToPage(j.page)
        val s = withTimeoutOrNull(20_000) { snapshotFlow { scrolls[j.page]?.takeIf { it.maxValue in 1 until Int.MAX_VALUE } }.filterNotNull().first() } ?: return@LaunchedEffect
        s.scrollTo((j.within * s.maxValue).toInt())
    }
    fun turn(by: Int) {
        val p = pager.currentPage; val to = (p + by).coerceIn(0, pages.size)
        if (panels) { if (steps.step(p, by) || steps.waits(p, by, !files[p].isNullOrEmpty())) return; if (to != p) steps.come(to, by) }
        scope.launch { pager.turnTo(to, atOnce) }
    }
    var height by remember { mutableIntStateOf(1000) }
    // By itself: down a tall page, then the next, a step at a time, sooner the faster it is.
    LaunchedEffect(auto, speed, panels, steps) {
        if (!auto) return@LaunchedEffect
        while (true) {
            // A panel is sooner read than a page.
            delay((16 - speed) * (if (panels && steps.count(pager.currentPage) > 1) 400L else 1000L))
            val s = scrolls[pager.currentPage]
            try {
                when {
                    panels && (steps.step(pager.currentPage, 1) || steps.waits(pager.currentPage, 1, !files[pager.currentPage].isNullOrEmpty())) -> {}
                    s != null && s.canScrollForward -> s.animateScrollBy(height * .8f)
                    pager.currentPage >= pages.size - 1 -> { onAutoEnd(); break }
                    else -> pager.turnTo(pager.currentPage + 1, atOnce)
                }
            } catch (e: CancellationException) { if (!isActive) throw e }
        }
    }
    keys.value = { k ->
        val down = when (k) { Key.DirectionDown, Key.Spacebar, Key.PageDown -> 1; Key.DirectionUp, Key.PageUp -> -1; else -> 0 }
        val by = when (k) { Key.DirectionRight -> if (backwards) -1 else 1; Key.DirectionLeft -> if (backwards) 1 else -1; else -> down }
        val scroll = scrolls[pager.currentPage]
        when {
            by == 0 -> {}
            down > 0 && scroll?.canScrollForward == true -> scope.launch { scroll.animateScrollBy(height * .8f) }
            down < 0 && scroll?.canScrollBackward == true -> scope.launch { scroll.animateScrollBy(-height * .8f) }
            else -> turn(by)
        }
        by != 0
    }
    var width by remember { mutableIntStateOf(1) }
    // A window wider than high (a computer's, a tablet on its side) shows each page whole, as a book's; a phone held
    // upright, as wide as it is, scrolling down.
    val wide = width > height
    // Only pages shaped as a book's (half as wide as high, or more): a webtoon's tall one, shown whole, would be a
    // sliver; it is as wide as the window instead, scrolling down. Its shape is known once it was drawn.
    // As the person chose: always whole, or never (as wide as the window, or as high).
    fun wholeAt(i: Int) = if (panels && (files[i]?.let { shapes[it] } ?: .7f) >= .5f) true else when (fit) { PageFit.Whole -> true; PageFit.Auto -> wide && (files[i]?.let { shapes[it] } ?: 0f) >= .55f; else -> false }
    // How large a page is in its [room], its picture and not what is around it; null until its shape is known.
    fun sheetAt(i: Int, room: Size): Size? {
        val shape = files[i]?.let { shapes[it] }?.takeIf { it > 0f } ?: return null
        if (wholeAt(i)) return minOf(room.width, room.height * shape).let { Size(it, it / shape) }
        if (fit == PageFit.Height) return Size(minOf(room.width, room.height * shape), room.height)
        val across = if (fit == PageFit.Width) room.width else with(density) { readingColumn(room.width.toDp(), room.height.toDp()).toPx() }
        return Size(across, minOf(room.height, across / shape))
    }
    // A trackpad's swipe (and its momentum after) or a wheel's turn is one page, not as far as it scrolls: a burst of
    // scrolling turns once, and its tail is let go. Up and down turn too where pages are shown whole.
    val turns = Modifier.pointerInput(wide, backwards, panels, steps) {
        // One gesture: its scrolling, across and down, until it rests a moment.
        var last = 0L; var across = 0f; var down = 0f; var turned = false
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.type != PointerEventType.Scroll) continue
                val d = e.changes.fold(Offset.Zero) { a, c -> a + c.scrollDelta }
                val now = e.changes.first().uptimeMillis
                if (now - last > 280) { across = 0f; down = 0f; turned = false }
                last = now
                across += d.x; down += d.y
                val whole = wholeAt(pager.currentPage)
                val sideways = kotlin.math.abs(d.x) > kotlin.math.abs(d.y)
                // Up and down on a tall page are its own scrolling: let through.
                if (!sideways && !whole) continue
                // What is sideways is never the pager's to scroll by itself: a trackpad's stray drift would move it.
                e.changes.forEach { it.consume() }
                if (turned) continue
                // Sideways only when the gesture is that, clearly and far enough: not a scroll down that wobbles at its end.
                if (kotlin.math.abs(across) >= 3f && kotlin.math.abs(across) > 2 * kotlin.math.abs(down)) { turned = true; onMove(); turn(if ((across > 0) != backwards) 1 else -1) }
                else if (whole && !sideways && kotlin.math.abs(down) >= 1f) { turned = true; onMove(); turn(if (down > 0) 1 else -1) }
            }
        }
    }
    HorizontalPager(pager, Modifier.fillMaxSize().onSizeChanged { width = it.width; height = it.height }.then(turns), reverseLayout = backwards, key = { it }, beyondViewportPageCount = 1,
        // A fling, however hard, turns one page.
        flingBehavior = onePageFling(pager, way == PageTurn.None)) { i ->
        // A page turned as in a book, curled over as the novel reader's is (Lims, Discord), where it curls.
        val turned = if (way != PageTurn.Curl) Modifier else Modifier.paperTurn(backwards, ground, paper,
            { room -> if (panels) room.width else sheetAt(i, room)?.let { maxOf(it.width, sheetAt(i + 1, room)?.width ?: 0f) } ?: room.width }, { room -> if (panels) room else sheetAt(i, room) }) { (pager.currentPage - i) + pager.currentPageOffsetFraction }
        if (i == pages.size) Box(turned.fillMaxSize().background(ground), Alignment.Center) { ChapterEnd(next, onNext) }
        else {
            LaunchedEffect(Unit) { want(i) }
            val file = files[i]
            // The pages beside it are here too: looked through before they are turned to.
            if (panels) LaunchedEffect(file, steps) { if (!file.isNullOrEmpty() && i !in steps.found) steps.found[i] = panelsIn(store.platform, file, backwards) }
            // Where the person chose ([TapZones]) turns the page, the middle shows what is over it.
            Zoomed(turned.fillMaxSize().background(ground).then(if (panels) Modifier.clipToBounds() else Modifier), { x, y -> zones.at(x, y, backwards).let { if (it != 0) { onMove(); turn(it) } else onTap() } },
                // A double tap shows the whole page, and goes back to its panel.
                still = if (panels) steps.at(i) to steps.whole else null, onDouble = { (panels && steps.count(i) > 1).also { if (it) steps.whole = !steps.whole } }) {
                if (panels && wholeAt(i)) {
                    if (i == start) LaunchedEffect(Unit) { placed = true }
                    val page = LocalPageLook.current
                    PanelView(if (file.isNullOrEmpty() || failed[i] != null) PagePanels.Whole else steps.found[i], steps.at(i), steps.whole, store.prefs.reader.otherPanels, { room -> sheetAt(i, room) }, if (page.crop && file != null) page.crops[file]?.takeIf { !it.none } else null, paper, store.light) {
                        PagePicture(file, failed[i], false, Modifier.fillMaxSize(), shapes, fit = true, close = true) { want(i) }
                    }
                }
                else if (wholeAt(i)) { if (i == start) LaunchedEffect(Unit) { placed = true }; PagePicture(files[i], failed[i], false, Modifier.fillMaxSize(), shapes, fit = true) { want(i) } }
                // As high as the window: one wider than it is moved across, from its right for manga read from the right.
                else if (fit == PageFit.Height) BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
                    if (i == start) LaunchedEffect(Unit) { placed = true }
                    val high = maxHeight; val w = high * (files[i]?.let { shapes[it] } ?: .7f)
                    val across = rememberScrollState()
                    if (backwards) LaunchedEffect(across.maxValue) { if (across.value == 0 && across.maxValue in 1 until Int.MAX_VALUE) across.scrollTo(across.maxValue) }
                    Box(if (w > maxWidth) Modifier.fillMaxSize().horizontalScroll(across) else Modifier) { PagePicture(files[i], failed[i], false, Modifier.size(w, high), shapes, fit = true) { want(i) } }
                }
                else {
                    val scroll = rememberScrollState()
                    DisposableEffect(i) { scrolls[i] = scroll; onDispose { scrolls.remove(i) } }
                    if (i == start && !placed) LaunchedEffect(scroll) {
                        withTimeoutOrNull(20_000) { snapshotFlow { scroll.maxValue.takeIf { it in 1 until Int.MAX_VALUE } }.filterNotNull().first() }
                        if (scroll.value == 0 && scroll.maxValue in 1 until Int.MAX_VALUE) scroll.scrollTo((startWithin * scroll.maxValue).toInt())
                        placed = true
                    }
                    // Its own size, known as it is laid out: not the window's, which is told a moment later.
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val column = if (fit == PageFit.Width) maxWidth else readingColumn(maxWidth, maxHeight); val tall = maxHeight
                        Column(Modifier.fillMaxSize().scrolls(scroll), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            PagePicture(files[i], failed[i], false, Modifier.width(column).heightIn(min = tall), shapes) { want(i) }
                        }
                    }
                }
            }
        }
    }
}

/** Pages (each's width over its height) that are a webtoon's tall slices: two or more known, and most of them that. */
internal fun webtoon(shapes: List<Float>) = shapes.size >= 2 && shapes.count { it < .55f } * 2 > shapes.size

/**
 * Pages two by two, as an open book: the first (a chapter's cover or title page) alone, and a page that doesn't pair
 * ([aloneAt]: a spread drawn across two) alone, so the pages after it pair as the book has them;
 * the last one left alone too.
 */
internal fun spreadsOf(count: Int, aloneAt: (Int) -> Boolean): List<List<Int>> {
    val out = mutableListOf<List<Int>>()
    if (count > 0) out += listOf(0)
    var i = 1
    while (i < count) {
        if (aloneAt(i) || i == count - 1 || aloneAt(i + 1)) { out += listOf(i); i++ } else { out += listOf(i, i + 1); i += 2 }
    }
    return out
}

/**
 * Two pages side by side, as a comic book lies open: the two together as large as the window holds them whole, meeting
 * at the spine in the middle, never scrolled; turned two at a time. [backwards] for manga read from the right, its
 * first page on the right.
 */
@Composable
private fun Spreads(
    pages: List<MangaPage>, start: Int, jump: Spot?, backwards: Boolean, files: Map<Int, String>, failed: Map<Int, String>, want: (Int) -> Unit, next: Episode?,
    shapes: MutableMap<String, Float>, onAt: (Int, Float) -> Unit, keys: MutableState<((Key) -> Boolean)?>, auto: Boolean, speed: Int, zones: TapZones, onAutoEnd: () -> Unit, onMove: () -> Unit, onTap: () -> Unit, onNext: () -> Unit,
) {
    val ground = LocalPageLook.current.ground
    val store = LocalStore.current; val density = LocalDensity.current
    // Curled, slid (as it is where graphics are light), or there at once.
    val way = store.prefs.reader.turn.here(store.light, PageTurn.Slide); val atOnce by rememberUpdatedState(way == PageTurn.None)
    fun shapeAt(i: Int) = files[i]?.let { shapes[it] }
    // Which pages are wider than high is known as they are drawn: the pairs after one change then.
    val spreads by remember(pages) { derivedStateOf { spreadsOf(pages.size) { i -> (shapeAt(i) ?: 0f) > 1f } } }
    fun spreadOf(page: Int) = spreads.indexOfFirst { page in it }.coerceAtLeast(0)
    val pager = rememberPagerState(spreadOf(start)) { spreads.size + 1 }
    val scope = rememberCoroutineScope()
    // The page that is read: the spread's last, so its end is the chapter's.
    var shownPage by remember { mutableIntStateOf(start) }
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage }.drop(1).collect { s -> val p = spreads.getOrNull(s)?.last() ?: pages.lastIndex; shownPage = p; onAt(p, 0f) }
    }
    // The pairs changed under it: still at the page that was read.
    LaunchedEffect(pager) {
        snapshotFlow { spreads }.drop(1).collect { s -> val at = spreadOf(shownPage); if (pager.currentPage < s.size && pager.currentPage != at && !pager.isScrollInProgress) pager.scrollToPage(at) }
    }
    LaunchedEffect(jump) { val j = jump ?: return@LaunchedEffect; shownPage = j.page; pager.scrollToPage(spreadOf(j.page)) }
    // The two spreads ahead of what is shown as well.
    LaunchedEffect(pager.currentPage, spreads) { spreads.getOrNull(pager.currentPage + 1)?.forEach(want); spreads.getOrNull(pager.currentPage + 2)?.forEach(want) }
    fun turn(by: Int) { scope.launch { pager.turnTo((pager.currentPage + by).coerceIn(0, spreads.size), atOnce) } }
    // By itself: the next two, a while apart, sooner the faster it is.
    LaunchedEffect(auto, speed) {
        if (!auto) return@LaunchedEffect
        while (true) {
            delay((16 - speed) * 1000L * 3 / 2)
            if (pager.currentPage >= spreads.size - 1) { onAutoEnd(); break }
            try { pager.turnTo(pager.currentPage + 1, atOnce) } catch (e: CancellationException) { if (!isActive) throw e }
        }
    }
    keys.value = { k ->
        val by = when (k) {
            Key.DirectionRight -> if (backwards) -1 else 1; Key.DirectionLeft -> if (backwards) 1 else -1
            Key.DirectionDown, Key.Spacebar, Key.PageDown -> 1; Key.DirectionUp, Key.PageUp -> -1; else -> 0
        }
        if (by != 0) turn(by)
        by != 0
    }
    // A trackpad's swipe or a wheel's turn, across or down, is one turn.
    val turns = Modifier.pointerInput(backwards) {
        var last = 0L; var across = 0f; var down = 0f; var turned = false
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.type != PointerEventType.Scroll) continue
                val d = e.changes.fold(Offset.Zero) { a, c -> a + c.scrollDelta }
                val now = e.changes.first().uptimeMillis
                if (now - last > 280) { across = 0f; down = 0f; turned = false }
                last = now; across += d.x; down += d.y
                e.changes.forEach { it.consume() }
                if (turned) continue
                if (kotlin.math.abs(across) >= 3f && kotlin.math.abs(across) > 2 * kotlin.math.abs(down)) { turned = true; onMove(); turn(if ((across > 0) != backwards) 1 else -1) }
                else if (kotlin.math.abs(down) >= 1f && kotlin.math.abs(down) > kotlin.math.abs(across)) { turned = true; onMove(); turn(if (down > 0) 1 else -1) }
            }
        }
    }
    HorizontalPager(pager, Modifier.fillMaxSize().then(turns), reverseLayout = backwards, beyondViewportPageCount = 1,
        flingBehavior = onePageFling(pager, way == PageTurn.None)) { s ->
        val pair = spreads.getOrNull(s)
        // Turned as one page is, the paper their margins and all.
        fun sheetAt(n: Int, room: Size) = spreads.getOrNull(n)?.let { p -> with(density) {
            val around = SPREAD_MARGIN.toPx() * 2; val seams = SPREAD_SPINE.toPx() * (p.size - 1); val shape = p.map { shapeAt(it) ?: .7f }.sum()
            val high = minOf(room.height - around, (room.width - around - seams) / shape)
            Size(high * shape + seams + around, high + around)
        } }
        val turned = if (way != PageTurn.Curl) Modifier else Modifier.paperTurn(backwards, ground, Color.White,
            { room -> sheetAt(s, room)?.let { maxOf(it.width, sheetAt(s + 1, room)?.width ?: 0f) } ?: room.width }, { room -> sheetAt(s, room) }) { (pager.currentPage - s) + pager.currentPageOffsetFraction }
        if (pair == null) Box(turned.fillMaxSize().background(ground), Alignment.Center) { ChapterEnd(next, onNext) }
        else Zoomed(turned.fillMaxSize().background(ground), { x, y -> zones.at(x, y, backwards).let { if (it != 0) { onMove(); turn(it) } else onTap() } }) {
            // Left to right as they lie: from the right, the first page is on the right.
            val laid = if (backwards) pair.reversed() else pair
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                // On white paper, as a book's pages are printed: a margin around them, so art drawn to a page's edge
                // (scans are often cut to it) reads as the page's, not as cut off; a thin dark line at the spine.
                val margin = SPREAD_MARGIN; val gap = SPREAD_SPINE
                // Each page's width over its height (a book's until it is drawn), and the height at which the two fill
                // the window's width or its height, whichever comes first.
                val shape = laid.map { shapeAt(it) ?: .7f }
                val high = minOf(maxHeight - margin * 2, (maxWidth - margin * 2 - gap * (laid.size - 1)) / shape.sum())
                Row(Modifier.background(Color.White).padding(margin)) {
                    laid.forEachIndexed { n, i ->
                        if (n > 0) Box(Modifier.size(gap, high).background(Color(0xFF3A3A3A)))
                        LaunchedEffect(i) { want(i) }
                        PagePicture(files[i], failed[i], false, Modifier.size(high * shape[n], high), shapes, fit = true) { want(i) }
                    }
                }
            }
        }
    }
}

/** The white paper around two pages side by side, and the line between them. */
private val SPREAD_MARGIN = 14.dp
private val SPREAD_SPINE = 2.dp

/** A chapter's page, and how far down it (0 to 1): where it is gone to, or was left. */
private class Spot(val data: String, val page: Int, val within: Float)

/**
 * Pinched larger, moved about, a double tap back; a plain tap is [onTap]'s, with where it was across and down (0 to 1).
 * Only a pinch zooms: two fingers both moving, apart or together, not a thumb resting at the edge while the other one
 * swipes (that zoomed the long strip as it was scrolled). A touch that stops [stopping]'s fling is no tap, nor half of a
 * double tap. Zoomed in, a finger moves the picture, never beyond its edges; in the long strip ([strip]) only across, as
 * up and down are the strip's own scrolling.
 */
@Composable
private fun Zoomed(modifier: Modifier, onTap: (Float, Float) -> Unit, strip: Boolean = false, stopping: () -> Boolean = { false }, /** Another one: what was zoomed is as it was. */ still: Any? = null, /** A double tap, where it does something else than zoom. */ onDouble: () -> Boolean = { false }, content: @Composable () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    // The tap as it is now: the tap zones may be changed while reading.
    val tap by rememberUpdatedState(onTap)
    val stops by rememberUpdatedState(stopping); val double by rememberUpdatedState(onDouble)
    LaunchedEffect(still) { scale = 1f; offset = Offset.Zero }
    fun kept(o: Offset, s: Float): Offset {
        val x = (s - 1f) * box.width / 2f; val y = (s - 1f) * box.height / 2f
        return Offset(o.x.coerceIn(-x, x), o.y.coerceIn(-y, y))
    }
    // The last two touches: where each went down, and whether it only stopped a fling.
    val touches = remember { arrayOf<Pair<Offset, Boolean>?>(null, null) }
    Box(modifier
        .onSizeChanged { box = it }
        // Two fingers: a pinch, seen before the strip or the pager takes it as a drag.
        .pointerInput(Unit) {
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                touches[0] = touches[1]
                touches[1] = first.position to stops()
                var pinching = false
                var starts = mapOf<androidx.compose.ui.input.pointer.PointerId, Offset>()
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    val down = e.changes.filter { it.pressed }
                    if (down.isEmpty()) break
                    // Where each finger was when the last one came or went.
                    if (down.size != starts.size || down.any { it.id !in starts }) starts = down.associate { it.id to it.position }
                    if (!pinching && down.size >= 2) {
                        val a = down[0]; val b = down[1]
                        pinching = pinches(starts.getValue(a.id), a.position, starts.getValue(b.id), b.position, slop)
                    }
                    if (pinching && down.size >= 2) {
                        val zoom = e.calculateZoom(); val pan = e.calculatePan()
                        val q = e.calculateCentroid() - Offset(box.width / 2f, box.height / 2f)
                        val s = (scale * zoom).coerceIn(1f, 4f)
                        // The point between the fingers stays under them.
                        offset = if (s == 1f) Offset.Zero else kept(q + pan - (q - offset) * (s / scale), s)
                        scale = s
                        e.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                }
            }
        }
        // Zoomed in, one finger moves the picture: what the strip or the pager doesn't take.
        .pointerInput(strip) {
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                var moved = Offset.Zero; var moving = false
                while (true) {
                    val e = awaitPointerEvent()
                    val down = e.changes.filter { it.pressed }
                    if (down.size != 1) { if (down.isEmpty()) break; continue }
                    val c = down[0]
                    if (scale <= 1f || (!moving && c.isConsumed)) continue
                    val d = c.position - c.previousPosition
                    if (!moving) {
                        moved += d
                        moving = if (strip) kotlin.math.abs(moved.x) > slop && kotlin.math.abs(moved.x) > kotlin.math.abs(moved.y) else moved.getDistance() > slop
                    }
                    if (moving) { offset = kept(offset + if (strip) Offset(d.x, 0f) else d, scale); c.consume() }
                }
            }
        }
        .pointerInput(Unit) {
            fun at(p: Offset) = tap(p.x / size.width.coerceAtLeast(1), p.y / size.height.coerceAtLeast(1))
            val near = 100.dp.toPx()
            detectTapGestures(onDoubleTap = { p ->
                val a = touches[0]; val b = touches[1]
                // Only two real taps, close together: one that stopped a fling, or a tap far off, is not a double tap.
                if (a != null && b != null && !a.second && !b.second && (a.first - b.first).getDistance() < near) { if (scale > 1f || !double()) { scale = if (scale > 1f) 1f else 2f; offset = Offset.Zero } }
                else if (b?.second != true) at(p)
            }) { p -> if (touches[1]?.second != true) at(p) }
        }
        .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }) { content() }
}

@Composable
private fun PagePicture(file: String?, failed: String?, strip: Boolean, modifier: Modifier, shapes: MutableMap<String, Float>?, fit: Boolean = false, guess: Float? = null, /** It will be looked at closer than it is laid out: read larger. */ close: Boolean = false, again: () -> Unit) {
    val type = LocalType.current; val look = LocalPageLook.current
    val context = LocalPlatformContext.current
    // What it says in another language, drawn over it ([lettered]), where it is being translated.
    val lettered = file?.let { LocalLettered.current[it] }
    // Its margins are cut from a page at a time, not from a strip's slices, whose gaps are the drawing's own.
    val cutting = look.crop && !strip && !file.isNullOrEmpty()
    // Its own width over its height, and the picture to find its margins in, once drawn.
    var raw by remember(file) { mutableStateOf<Float?>(null) }
    var image by remember(file) { mutableStateOf<coil3.Image?>(null) }
    if (cutting) LaunchedEffect(file, image) {
        val i = image ?: return@LaunchedEffect
        if (file!! !in look.crops) look.crops[file] = withContext(Dispatchers.Default) { runCatching { bordersOfImage(i) }.getOrDefault(Crop.None) }
        image = null
    }
    val crop = if (cutting) look.crops[file!!]?.takeIf { !it.none } else null
    // Its shape, as the reader lays it out: what is shown of it.
    if (shapes != null && !file.isNullOrEmpty()) LaunchedEffect(raw, crop) { raw?.let { shapes[file] = crop?.shape(it) ?: it } }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val w = with(density) { maxWidth.toPx().toInt().coerceAtLeast(1) }
        val known = file?.let { shapes?.get(it) }
        val tall = if (strip) (if (known != null) maxWidth / known else if (guess != null && guess > 0f) maxWidth / guess else maxWidth * 1.4f) else with(density) { if (constraints.hasBoundedHeight) maxHeight else constraints.minHeight.toDp() }
        // Its size, read from its file first where it is shown as wide as its room: too long to be one picture, it is read in pieces.
        var broken by remember(file) { mutableStateOf(false) }
        // Its margins cut too (Crop borders, page by page): one too long for a picture is read in pieces as it is, uncut, where
        // it was shrunk to be cut and blown up again, still a blur in 1.1.0 (the same Discord thread, 2026-12-15).
        val dims by produceState<Pair<Int, Int>?>(null, file, fit) { value = if (fit || file.isNullOrEmpty()) null else runCatching { pageDims(file) }.getOrNull() ?: (0 to 0) }
        val cuts = dims?.let { (iw, ih) -> pieces(iw, ih, w) }
        // Its picture couldn't be read: said, with Try again, where it was a blank page (King of Shojo's, Discord, 2026-12-17).
        var unread by remember(file) { mutableStateOf(false) }
        val why = failed ?: if (unread) tr("This page could not be loaded") else null
        when {
            why != null -> Column(Modifier.fillMaxWidth().height(if (strip) 320.dp else tall).padding(24.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                Txt(why, type.small.copy(color = look.ink), maxLines = 3); Button(tr("Try again"), null, Look.Plain) { unread = false; broken = false; again() }
            }
            file.isNullOrEmpty() -> Box(Modifier.fillMaxWidth().height(tall), Alignment.Center) { Busy() }
            // Shown as wide as its room and longer than one picture may be: read in pieces ([TallPage]), as sharp as it is.
            !fit && !broken && (dims == null || cuts != null) -> {
                val d = dims; val c = cuts
                if (d == null || c == null) Box(Modifier.fillMaxWidth().height(tall))
                else {
                    LaunchedEffect(d) { raw = d.first.toFloat() / d.second }
                    TallPage(file, d, c, w, look.filter, Modifier.fillMaxWidth().lettered(lettered, ContentScale.FillBounds)) { broken = true }
                }
            }
            else -> {
                // A webtoon's page may be very long: as wide as it is shown, however tall, up to what a picture can be and still be
                // drawn (Android's 100 MB). Six widths at most, as it was, shrank a long manhwa slice and blew it up again: blurred.
                // Not a hardware picture: one taller than the graphics chip's largest can't be made, where an ordinary one is drawn in tiles.
                // Nor held to Coil's 4096 a side, which shrank an 800 by 9000 page (Shinigami's) to a third and blew it up again (Discord).
                val read = if (close) maxOf(w, minOf(w * 5 / 2, 2200)) else w
                val request = remember(file, read) { ImageRequest.Builder(context).data("file://$file").size(read, tallest(read)).maxBitmapSize(pageMost(read)).scale(Scale.FIT).software().moving().build() }
                // Its room is kept until it is drawn: a strip of pages with none would seem read to its end.
                var drawn by remember(file) { mutableStateOf(false) }
                // One that moves (an AVIF sequence, a GIF): its pictures in turn, once read, over the first.
                val moves by produceState<Frames?>(null, file, w) { value = runCatching { pageFrames(file, w) }.getOrNull() }
                LaunchedEffect(moves) { moves?.pictures?.firstOrNull()?.let { p -> if (p.width > 0 && p.height > 0) raw = p.width.toFloat() / p.height }; if (moves != null) drawn = true }
                @Composable fun picture(m: Modifier, scale: ContentScale) = moves?.let { f -> Moving(f, m, scale, look.filter) } ?: AsyncImage(request, null, m, contentScale = scale, colorFilter = look.filter, filterQuality = FilterQuality.High, onError = { drawn = true; unread = true }, onSuccess = { got ->
                    drawn = true
                    val size = got.painter.intrinsicSize
                    if (size.width > 0f && size.height > 0f) raw = size.width / size.height
                    if (cutting) image = got.result.image
                })
                // Its margins cut: what is inside them in a room of that shape, as large as the page's would be.
                if (crop != null && known != null) Box((if (fit) Modifier.fillMaxSize().wrapContentSize().aspectRatio(known) else Modifier.fillMaxWidth().aspectRatio(known)).clipToBounds()) {
                    picture(Modifier.cropped(crop).lettered(lettered, ContentScale.FillBounds), ContentScale.FillBounds)
                }
                else picture((if (fit) Modifier.fillMaxSize() else Modifier.fillMaxWidth().then(if (known != null && strip) Modifier.height(tall) else if (drawn) Modifier else Modifier.height(tall)))
                    .lettered(lettered, if (fit) ContentScale.Fit else ContentScale.FillWidth), if (fit) ContentScale.Fit else ContentScale.FillWidth)
            }
        }
    }
}

/** A page's pictures in turn, each as long as it says, round and round: read as they come where it has too many to keep. */
@Composable
private fun Moving(f: Frames, modifier: Modifier, scale: ContentScale, filter: androidx.compose.ui.graphics.ColorFilter?) {
    var shown by remember(f) { mutableStateOf(f.pictures[0]) }
    DisposableEffect(f) { onDispose { f.close() } }
    LaunchedEffect(f) {
        val read = f.read
        if (read == null) { var i = 0; while (true) { kotlinx.coroutines.delay(f.ms[i].coerceAtLeast(20).toLong()); i = (i + 1) % f.pictures.size; shown = f.pictures[i] } }
        // The next read while this one shows: shown when its time is up, or once read where reading it takes longer.
        var i = 0
        while (true) {
            val from = kotlin.time.TimeSource.Monotonic.markNow(); val next = (i + 1) % f.ms.size
            val p = withContext(Dispatchers.Default) { read(next) } ?: return@LaunchedEffect
            kotlinx.coroutines.delay((f.ms[i].coerceAtLeast(20) - from.elapsedNow().inWholeMilliseconds).coerceAtLeast(0))
            shown = p; i = next
        }
    }
    androidx.compose.foundation.Image(shown, null, modifier, contentScale = scale, colorFilter = filter, filterQuality = FilterQuality.High)
}

/** The most Coil may decode a page [w] wide to: no less than it is asked for ([tallest]), where its own 4096 a side would shrink a long page. */
internal fun pageMost(w: Int) = coil3.size.Size(maxOf(w, 4096), maxOf(tallest(w), 4096))

/** How tall a page [w] wide may be decoded: 20 million pixels (80 MB), and never past 16384, the most a picture's side may be on many devices. */
internal fun tallest(w: Int) = (20_000_000 / w.coerceAtLeast(1)).coerceIn(w * 6, 16_384.coerceAtLeast(w * 6))

@Composable
private fun ChapterEnd(next: Episode?, onNext: () -> Unit) {
    val type = LocalType.current; val ink = LocalPageLook.current.ink
    Column(Modifier.fillMaxWidth().padding(vertical = 60.dp, horizontal = 24.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
        Txt(tr("End of the chapter"), type.row.copy(color = ink))
        if (next != null) Button(tr("Next: {1}", next.label), Icons.next, Look.Primary) { onNext() }
        else Txt(tr("That's the last chapter there is"), type.body.copy(color = ink.copy(alpha = .7f)))
    }
}

/** Between two chapters in one strip: the one that ends here and the one that begins, whichever way it is come to. */
@Composable
private fun ChapterJoin(ended: Episode, begins: Episode, modifier: Modifier) {
    val type = LocalType.current; val ink = LocalPageLook.current.ink; val center = androidx.compose.ui.text.style.TextAlign.Center
    Box(modifier.padding(horizontal = 16.dp, vertical = 48.dp), Alignment.Center) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().background(ink.copy(alpha = .08f), RoundedCornerShape(24.dp)).padding(horizontal = 20.dp, vertical = 24.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
            Txt(tr("End of the chapter"), type.small.copy(color = ink.copy(alpha = .65f), textAlign = center), maxLines = 2)
            Txt(ended.label, type.body.copy(color = ink.copy(alpha = .85f), textAlign = center), maxLines = 2)
            Spacer(Modifier.height(12.dp))
            Txt(tr("Next chapter"), type.small.copy(color = ink.copy(alpha = .65f), textAlign = center), maxLines = 2)
            Txt(begins.label, type.row.copy(color = ink, textAlign = center), maxLines = 3)
        }
    }
}

private fun Modifier.onSizeKnown(wide: Boolean = false, got: (Int) -> Unit) = onSizeChanged { got(if (wide) it.width else it.height) }
