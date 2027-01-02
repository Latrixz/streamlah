package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** How far into a chapter, as Keep watching keeps it: of a thousand. */
private const val WHOLE = 1000L

/**
 * A novel's chapter: its words in a column of their own width, on the paper and in the letters chosen. A tap shows and
 * hides what is over it. Where it is (how far down) goes to Keep watching; the end of the chapter leads to the next.
 */
@Composable
fun NovelReaderScreen(r: Screen.Novel, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val wide = LocalWide.current
    val chapter = r.chapters[r.index]
    // Kept for whom it was opened by: a private space that locks under it (the app put away, or closed) had its chapter in the profile's Keep watching.
    remember(r) { if (r.whose == null) r.whose = store.whose }
    fun left(e: Episode, at: Long, of: Long, within: Float) = if (r.preview) Unit else store.keepsFor(r.whose, r.title.key + "|" + e.id) { store.watched(r.title, e, at, of, within) }
    fun opened() { if (!r.preview) store.keepsFor(r.whose, "open|" + r.title.key) { store.opened(r.title, chapter) } }
    // From Keep watching only the chapter is known: the rest come with the title.
    LaunchedEffect(r) {
        if (!r.partial) return@LaunchedEffect
        val d = try { store.details(r.title) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: return@LaunchedEffect
        val at = d.episodes.indexOfFirst { it.data == chapter.data }.takeIf { it >= 0 } ?: sameAddress(d.episodes, chapter.data)?.let(d.episodes::indexOf) ?: d.episodes.indexOfFirst { it.number != null && it.number == chapter.number }
        if (at >= 0) { r.chapters = d.episodes; r.index = at }
    }
    var raw by remember(chapter.data) { mutableStateOf<List<Passage>?>(null) }
    var error by remember(chapter.data) { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val next = r.chapters.getOrNull(r.index + 1); val before = r.chapters.getOrNull(r.index - 1)
    LaunchedEffect(chapter.data, attempt) {
        error = null
        try { raw = store.novelChapter(r.title, chapter); opened() }
        catch (e: CancellationException) { throw e } catch (t: Throwable) { error = t.message ?: tr("This chapter could not be opened") }
        // The next one ready by the time this one ends.
        if (raw != null && next != null) runCatching { store.novelChapter(r.title, next) }
    }
    // Translated, where the person asked: the original shown meanwhile, and where it can't be.
    val source = store.source(r.title.source)?.lang
    val into = if (store.prefs.novelTranslate) translateTarget(store.prefs) else null
    val by = ownAiOf(store.prefs, store.saved.keys)
    var translated by remember(chapter.data, into, by) { mutableStateOf<List<Passage>?>(null) }
    var translating by remember(chapter.data, into, by) { mutableStateOf(false) }
    // The model on this device short of memory just then: said over the chapter, with Google for it instead ([google]) or again.
    var short by remember(chapter.data, into, by) { mutableStateOf(false) }
    var google by remember(chapter.data, into, by) { mutableStateOf(false) }
    var again by remember(chapter.data) { mutableIntStateOf(0) }
    // The novel's own words (its glossary): written the person's way in the translation, and in the original too where they turned that on.
    val terms by remember(r.title.key) { derivedStateOf { store.terms(r.title) } }
    val glossary = remember(terms) { Glossary(terms.map { it.second }) }
    LaunchedEffect(raw, into, by, google, again, glossary) {
        val got = raw ?: return@LaunchedEffect
        if (into == null) return@LaunchedEffect
        translating = true; short = false
        var partly = false
        // Downloaded translated: from its page beside it, with no connection. Paragraphs shown as they are translated.
        translated = try { store.downloads.readIn(r.title, chapter.data, got, into, source, glossary, sofar = { translated = it }, google = google) { partly = true } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        translating = false
        if (translated == null && !google && by?.onDevice == true && aiTurnedAway?.short == true) short = true
        else if (translated == null) store.notice = tr("This chapter couldn't be translated")
        // Some paragraphs left as they were (an AI busy or at its limit): said, and asked again when it is opened again.
        else if (partly) store.notice = tr("Only part of this chapter could be translated. Open it again to try the rest")
        // The next one translated too, by the time this one ends.
        else if (next != null) runCatching { translateChapter(store.platform, r.title.key + "|" + next.data, store.novelChapter(r.title, next), into, source, glossary) }
    }
    val swaps = !glossary.empty && store.swapsTerms(r.title)
    val own = remember(raw, glossary, swaps) { if (swaps) raw?.let(glossary::swapped) else raw }
    val text = if (into != null) translated ?: own else own
    var shown by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf(false) }
    // Read aloud: the passage and sentence being said, and the word where the voice tells it. A chapter gone to is read from its top.
    val voice = store.voice
    var aloud by remember { mutableStateOf(false) }
    var fromTop by remember { mutableStateOf(false) }
    var restart by remember { mutableIntStateOf(0) }
    // Page by page, the chapter before is opened at its last page.
    var openAtEnd by remember { mutableStateOf(false) }
    // A highlight of another chapter gone to from the list: that chapter opens at it.
    var aim by remember { mutableStateOf<Bookmark?>(null) }
    fun go(to: Int, atEnd: Boolean = false) { if (to in r.chapters.indices) { aim = null; r.index = to; shown = false; panel = false; fromTop = true; openAtEnd = atEnd } }
    val paged = store.prefs.bookPages
    val turns = remember(chapter.data) { BookTurns() }
    // Where it is, as the passage and the character at the top of what is shown: kept from scrolling to pages and back.
    var mark by remember(chapter.data) { mutableStateOf<Pair<Int, Int>?>(null) }
    var spot by remember(chapter.data) { mutableStateOf<Pair<Int, Int>?>(null) }
    var word by remember(chapter.data) { mutableStateOf<IntRange?>(null) }
    val opening = remember(r) { r.chapters[r.index].data }
    val aimed = aim?.takeIf { it.data == chapter.data }
    val startWithin = if (aimed != null) aimed.within else if (chapter.data == opening) r.startWithin.coerceIn(0f, 1f) else 0f
    val startChar = if (aimed != null) aimed.mark?.from ?: 0 else if (chapter.data == opening) r.startChar else 0
    val list = rememberLazyListState()
    val count = text?.size ?: 0
    /** To a passage's character, scrolling: its paragraph brought to the top, and as far down it as the character is; [below] of the screen left over it. */
    suspend fun scrollTo(p: NovelPlace, below: Float = 0f) {
        list.scrollToItem(p.at + 1)
        val long = (text?.getOrNull(p.at) as? Passage.Text)?.text?.length ?: 0
        val l = list.layoutInfo
        val high = l.visibleItemsInfo.firstOrNull { it.index == p.at + 1 }?.size ?: 0
        val by = (if (long > 0) high * (p.char.toFloat() / long) else 0f) - below * (l.viewportEndOffset - l.viewportStartOffset)
        if (by != 0f) list.scrollBy(by)
    }
    // Back to where it was left, by the passage that far down; a highlight's own line.
    LaunchedEffect(chapter.data, count) { if (count > 0 && !paged) (startWithin * count).toInt().coerceIn(0, count - 1).let { if (startChar > 0) scrollTo(NovelPlace(it, startChar), .2f) else list.scrollToItem(if (startWithin > 0f) 1 + it else 0) } }
    // Scrolled again after pages: where they were. Scrolling, the passage at the top is where it is.
    LaunchedEffect(paged, count) {
        if (paged || count == 0) return@LaunchedEffect
        mark?.let { list.scrollToItem(it.first + 1) }
        snapshotFlow { list.firstVisibleItemIndex }.collect { mark = (it - 1).coerceAtLeast(0) to 0 }
    }
    var bookWithin by remember(chapter.data) { mutableFloatStateOf(startWithin) }
    // Kept as a bookmark: the paragraph at the top of what is shown, or one held; the key is lit where one is kept at it.
    fun here(i: Int = mark?.first ?: 0): Bookmark {
        val words = (text?.getOrNull(i) as? Passage.Text)?.text?.trim()?.let { if (it.length > 90) it.take(90).trimEnd() + "…" else it }
        return Bookmark(r.title, chapter.data, chapter.name, chapter.season, chapter.number, page = i, within = ((i + .5f) / count.coerceAtLeast(1)).coerceIn(0f, 1f), words = words)
    }
    // Its highlights, where their words are in what is shown (translated, the original's aren't).
    val marks = remember(store.bookmarked, store.saved.profile, store.space, text, chapter.data) { store.bookmarks(r.title).filter { it.second.mark != null && it.second.data == chapter.data }.mapNotNull { (k, b) -> spanOf(b, text.orEmpty())?.let { k to it } } }
    val lines = remember(marks, text) { linesOf(marks.map { (k, s) -> s to (store.bookmarked[k]?.mark?.pen ?: Pen.Orange) }, text.orEmpty()) }
    // Words chosen to copy (or highlight): the reader's own bar over them.
    val chosen = remember(chapter.data) { ChosenWords() }
    OwnWordsBar()
    SideEffect { chosen.passed = shown && store.platform.keyed }
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val keptHere = count > 0 && store.bookmarks(r.title).any { it.second.mark == null && it.second.data == chapter.data && it.second.page == (mark?.first ?: 0) }
    // Gone to straight, along the bar: where it was read before the first of such jumps, for Back to; the place the bar is held at,
    // before it is let go; and while it goes, no scrolling of the person's (the bars stay).
    var back by remember(chapter.data) { mutableStateOf<Left?>(null) }
    val held = remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(chapter.data, paged) { held.value = null }
    var jumping by remember { mutableStateOf(false) }
    // How far down: the passage at the top of the screen, of all of them; the end shown is the whole of it.
    fun place(): Float {
        val l = list.layoutInfo
        if (count == 0 || l.totalItemsCount == 0) return 0f
        if (l.visibleItemsInfo.any { it.index == l.totalItemsCount - 1 }) return 1f
        val first = l.visibleItemsInfo.firstOrNull() ?: return 0f
        val part = if (first.size > 0) (-first.offset).toFloat() / first.size else 0f
        return ((first.index - 1 + part.coerceIn(0f, 1f)) / count).coerceIn(0f, 1f)
    }
    // The sentence being said kept in sight: its paragraph brought up to near the top where it isn't.
    suspend fun follow(i: Int) {
        val l = list.layoutInfo; val h = (l.viewportEndOffset - l.viewportStartOffset).toFloat()
        val item = l.visibleItemsInfo.firstOrNull { it.index == i + 1 }
        if (item != null && item.offset >= h * .08f && item.offset <= h * .7f) return
        if (item != null && item.offset < h * .08f && item.offset + item.size > h * .45f) return
        list.animateScrollToItem(i + 1); list.animateScrollBy(-h * .2f)
    }
    // Read aloud in the language it is shown in.
    val ofBook = if (r.title.ownBook) store.ownBooks.book(r.title.url)?.lang else null
    val written = remember(raw, source, ofBook) { languageRead(source, ofBook, store.platform.language, Lang.code, raw.orEmpty().asSequence().filterIsInstance<Passage.Text>().take(40).map { it.text }.toList()) }
    val lang = if (into != null && translated != null) into else written
    // The words the spot is in: translated (or shown as the original again) while it is read, it goes on in the new words from as far.
    var spoken by remember(chapter.data) { mutableStateOf<List<Passage>?>(null) }
    LaunchedEffect(aloud, chapter.data, count, restart, text) {
        val v = voice ?: return@LaunchedEffect
        val all = text ?: return@LaunchedEffect
        if (!aloud) { word = null; return@LaunchedEffect }
        // One voice at a time: music that plays waits.
        if (store.music.player.playing) store.music.player.pause()
        val was = spoken; spoken = all
        val start = spot?.let { (i, k) -> if (was == null || was === all) i to k else i to sameSentence(was.getOrNull(i), all.getOrNull(i), k) } ?: if (fromTop) (startWithin * count).toInt().coerceIn(0, all.lastIndex) to 0 else if (store.prefs.bookPages) (mark?.first ?: 0).coerceIn(0, all.lastIndex) to 0 else (list.firstVisibleItemIndex - 1).coerceIn(0, all.lastIndex) to 0
        fromTop = false
        for (i in start.first until all.size) {
            val x = all[i] as? Passage.Text ?: continue
            val parts = sentences(x.text)
            for ((k, s) in parts.withIndex()) {
                if (i == start.first && k < start.second) continue
                spot = i to k; word = null
                if (store.prefs.bookPages) turns.show(i, s.first) else follow(i)
                // The next sentence asked for while this one is said: an online voice takes a moment to answer.
                val after = parts.getOrNull(k + 1)?.let { x.text.substring(it.first, it.last + 1) }
                    ?: all.drop(i + 1).firstNotNullOfOrNull { (it as? Passage.Text)?.text?.let { t -> sentences(t).firstOrNull()?.let { r -> t.substring(r.first, r.last + 1) } } }
                if (after != null) launch { runCatching { v.prepare(after, lang, store.prefs.bookRate, store.prefs.bookVoices[lang]) } }
                // Only onward: a word told late, or counted again from somewhere else, never lights one behind.
                var last = -1
                v.say(x.text.substring(s.first, s.last + 1), lang, store.prefs.bookRate, store.prefs.bookVoices[lang]) { a, b -> if (a > last) { last = a; word = (s.first + a) until (s.first + b) } }
            }
        }
        // The chapter said: on to the next, still aloud.
        word = null
        if (next != null) go(r.index + 1) else { aloud = false; spot = null }
    }
    DisposableEffect(Unit) { onDispose { voice?.stop() } }
    val voices by produceState(emptyList<VoiceChoice>(), voice, store.prefs.onlineVoices) { value = runCatching { voice?.voices() }.getOrNull().orEmpty() }
    var within by remember(chapter.data) { mutableFloatStateOf(startWithin) }
    LaunchedEffect(chapter.data, count, paged) { if (count > 0) snapshotFlow { if (paged) bookWithin else place() }.collectLatest { w -> within = w; delay(800); left(chapter, (w * WHOLE).toLong().coerceIn(1, WHOLE), WHOLE, w) } }
    DisposableEffect(chapter.data, count) { onDispose { if (count > 0) left(chapter, (within * WHOLE).toLong().coerceIn(1, WHOLE), WHOLE, within) } }
    // MangaBaka, as the manga reader tells it: reading as a chapter opens, its number once it is read (as long as a place is held to be kept).
    LaunchedEffect(chapter.data, count, r.preview) {
        if (r.preview) return@LaunchedEffect
        val n = chapter.number ?: MangaParts.numberIn(chapter.name)?.takeIf { it == kotlin.math.floor(it) }?.toInt() ?: return@LaunchedEffect
        if (count == 0 || Tracker.MangaBaka !in store.trackers.logins || !r.title.toldRead) return@LaunchedEffect
        val w = readAs(r.title, n)
        store.trackers.now(w, "start", 0f)
        fun tell() { if (finished((within * WHOLE).toLong(), WHOLE)) store.trackers.owe("m|" + r.title.key + "|" + chapter.data.hashCode(), w, true, 1f) }
        // Left, or turned to the next, before that moment's wait was over: told then.
        try { snapshotFlow { finished((within * WHOLE).toLong(), WHOLE) }.collectLatest { if (it) { delay(1000); tell() } } } finally { tell() }
    }
    // What is read hides what is over it.
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress }.collect { if (it && !panel && !jumping) shown = false } }
    // And a word's card, which would stay where its word no longer is.
    LaunchedEffect(list, turns, chosen) { snapshotFlow { list.isScrollInProgress to turns.at }.drop(1).collect { if (chosen.card != null) chosen.letGo() } }
    if (store.platform.tellsDiscord) {
        val since = remember { store.platform.now() }
        DisposableEffect(chapter.data, store.prefs.discord) {
            store.platform.showing(if (store.prefs.discord && !store.adult) reading(r.title, chapter, since) else null)
            onDispose { store.platform.showing(null) }
        }
    }
    DisposableEffect(Unit) { store.platform.fullScreen(true); onDispose { store.platform.fullScreen(false) } }
    // The sounds chosen to read to.
    PlaysAmbience(store) { aloud }
    // The screen kept on while reading, where the person wants it.
    DisposableEffect(store.prefs.bookAwake) { store.platform.keepAwake(store.prefs.bookAwake); onDispose { store.platform.keepAwake(false) } }
    // Scrolling by itself, for now (not kept): a little each frame, faster with the speed; it stops at the chapter's end.
    var auto by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    LaunchedEffect(auto, store.prefs.bookSpeed, chapter.data, count, paged) {
        if (!auto || count == 0) return@LaunchedEffect
        // Page by page: a page turned at a time, sooner the faster it is, until the chapter's last.
        if (paged) {
            while (true) {
                delay((16 - store.prefs.bookSpeed) * 1000L)
                if (turns.last() || !turns.turn(1)) { auto = false; break }
            }
            return@LaunchedEffect
        }
        val perSecond = with(density) { (6 * store.prefs.bookSpeed).dp.toPx() }
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val step = perSecond * (now - last) / 1e9f; last = now
            try { list.scrollBy(step) } catch (e: CancellationException) { if (!isActive) throw e }
            if (!list.canScrollForward) { auto = false; break }
        }
    }

    val p = store.prefs
    val paper = Color(p.paper.ground); val ink = Color(p.paper.ink)
    val letters = bookFamily(p.bookLetters)
    val (sideRoom, endRoom) = bookRoom(p, wide)
    // Each paragraph laid out as its own words go: English left to right in an Arabic app, Arabic right to left in an English one.
    val words = TextStyle(color = ink, fontSize = p.bookSize.sp, lineHeight = (p.bookSize * p.bookLines).sp, fontFamily = letters, textDirection = androidx.compose.ui.text.style.TextDirection.Content)
    val heading = words.copy(fontWeight = FontWeight.Bold, fontSize = (p.bookSize * 1.15f).sp)
    // A colour over the page, as a night light, as chosen.
    val tint = Modifier.fillMaxSize().tinted(p.bookTint, p.bookTintStrength)
    // The chapter's end: the next one's name and the way to it.
    val ending: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth(.3f).height(1.dp).background(ink.copy(alpha = .25f)))
            if (next != null) {
                Txt(next.label, type.label.copy(color = ink), maxLines = 2)
                Button(tr("Next chapter"), Icons.next, Look.Primary) { go(r.index + 1) }
            } else Txt(tr("The last chapter there is, for now"), type.body.copy(color = ink.copy(alpha = .7f)), maxLines = 2)
        }
    }
    // A passage's words (page by page, those on a page) with what is highlighted in them, and the sentence being said and its word lit.
    fun drawn(at: Int, from: Int = 0, to: Int = Int.MAX_VALUE): AnnotatedString {
        val here = spot?.takeIf { it.first == at }
        val x = text?.getOrNull(at) as? Passage.Text ?: return AnnotatedString("")
        val part = x.text.substring(from.coerceAtMost(x.text.length), to.coerceIn(from, x.text.length)).trimEnd('\n')
        return buildAnnotatedString {
            append(part)
            fun light(a: Int, b: Int, with: Color) { val s = (a - from).coerceIn(0, part.length); val e = (b - from).coerceIn(s, part.length); if (e > s) addStyle(SpanStyle(background = with), s, e) }
            // Which words these are, for those chosen to be known by ([ChosenWords.span]).
            if (part.isNotEmpty()) addStringAnnotation(DRAWN_WORDS, "$at:$from:${part.length}", 0, part.length)
            lines[at]?.forEach { light(it.at.first, it.at.last + 1, it.pen.ink) }
            if (here != null) {
                sentences(x.text).getOrNull(here.second)?.let { light(it.first, it.last + 1, Ink.pandan.copy(alpha = .3f)) }
                word?.let { light(it.first, it.last + 1, Ink.pandan.copy(alpha = .7f)) }
            }
        }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.take() }
    val scope = rememberCoroutineScope()
    fun saveAudio() = askSaveAudio(store, nav, SaveAudio(r, lang, if (translated != null) into else null, text.orEmpty().filterIsInstance<Passage.Text>().joinToString("\n") { it.text }))
    fun by(screens: Float) = scope.launch { list.animateScrollBy(screens * (list.layoutInfo.viewportEndOffset - list.layoutInfo.viewportStartOffset) * .85f) }
    // A page on or back; past the chapter's ends, the next or the one before.
    fun page(by: Int) { if (!turns.turn(by) && by > 0 && next != null && turns.last()) go(r.index + 1) }
    fun leave() { if (back == null) back = if (paged) turns.begins(turns.at)?.let { Left(it, null, 0) } ?: mark?.let { Left(NovelPlace(it.first, it.second), null, 0) }
        else Left(NovelPlace((list.firstVisibleItemIndex - 1).coerceAtLeast(0), 0), (within * 100).toInt(), list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset) }
    fun jump(to: NovelPlace?, move: suspend () -> Unit) {
        // Read aloud (or paused in it): it goes on from there, not back to where the voice was.
        val all = text
        if (to != null && all != null && (aloud || spot != null)) { spot = sentenceFrom(all, to); word = null; if (aloud) restart++ }
        scope.launch { jumping = true; try { move(); repeat(3) { withFrameNanos {} } } finally { jumping = false } }
    }
    // Along the bar: a spread of pages, or a percent of what is scrolled.
    fun goTo(n: Int) {
        val all = text ?: return
        if (paged) { if (n == turns.at) return; leave(); jump(turns.begins(n)) { turns.go(n) } }
        else { leave(); val to = if (n == 0) NovelPlace(0, 0) else placeAt(all, n / 100f); jump(to) { when (n) { 0 -> list.scrollToItem(0); 100 -> list.scrollToItem(all.size + 1); else -> scrollTo(to) } } }
    }
    /** To one highlighted, from the list: in this chapter, or the one it is in. */
    fun goTo(b: Bookmark) {
        if (b.data == chapter.data && count > 0) {
            val to = text?.let { spanOf(b, it) }?.from ?: NovelPlace(b.page.coerceIn(0, count - 1), b.mark?.from ?: 0)
            leave(); jump(to) { if (paged) turns.go(turns.spreadOf(to)) else scrollTo(to, .2f) }
            return
        }
        val i = r.chapters.indexOfFirst { it.data == b.data }
        if (i < 0) nav.push(openBookmark(b)) else { go(i); aim = b }
    }
    fun goBack() {
        val b = back ?: return
        back = null
        jump(b.place) { if (paged) turns.go(turns.spreadOf(b.place)) else if (b.percent != null) list.scrollToItem(b.item, b.offset) else scrollTo(b.place) }
    }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    // A remote's way onto the bars: OK shows them with the focus on them, its arrows going from key to key and OK pressing one;
    // Back hides them, and the arrows scroll again.
    var topIn by remember { mutableStateOf(false) }; var bottomIn by remember { mutableStateOf(false) }; var midIn by remember { mutableStateOf(false) }
    val barFirst = remember { FocusRequester() }
    var toBar by remember { mutableIntStateOf(0) }
    LaunchedEffect(toBar) { if (toBar > 0 && shown) barFirst.take() }
    LaunchedEffect(shown) { if (!shown && store.platform.keyed) focus.take() }
    Box(Modifier.fillMaxSize().background(paper).origin { origin = it }.focusRequester(focus).focusable().onPreviewKeyEvent { k ->
        // The panel's own keys (its Back closes it).
        if (panel) return@onPreviewKeyEvent false
        if (chosen.card != null && k.key == Key.Escape) { if (k.type == KeyEventType.KeyDown) chosen.letGo(); return@onPreviewKeyEvent true }
        // B, on a keyboard: a bookmark at the paragraph at the top, or taken away; from the bars too.
        if (k.key == Key.B) { if (k.type == KeyEventType.KeyDown && count > 0) markHere(store, nav, here()); return@onPreviewKeyEvent true }
        if (shown && (topIn || bottomIn || midIn)) {
            if (k.key != Key.Back && k.key != Key.Escape) return@onPreviewKeyEvent false
            // A place held on the bar is let go of first.
            if (k.type == KeyEventType.KeyDown) { if (held.value != null) held.value = null else { shown = false; panel = false } }
            return@onPreviewKeyEvent true
        }
        // Volume keys scroll a screen where the person asked: down onward, up back (or the other way round).
        if ((k.key == Key.VolumeUp || k.key == Key.VolumeDown) && p.bookVolumeKeys && store.platform.volumeKeys) {
            if (k.type == KeyEventType.KeyDown) (if ((k.key == Key.VolumeDown) != p.bookVolumeInverted) 1 else -1).let { if (paged) page(it) else by(it.toFloat()) }
            return@onPreviewKeyEvent true
        }
        if (k.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when {
            k.isOk -> { shown = !shown; if (!shown) panel = false; if (shown && store.platform.keyed) toBar++; true }
            panel || shown -> false
            // Page by page, every way turns a page (from the right, Left goes on).
            paged && (k.key == Key.DirectionDown || k.key == Key.PageDown || k.key == Key.Spacebar || k.key == (if (rtl) Key.DirectionLeft else Key.DirectionRight)) -> { page(1); true }
            paged && (k.key == Key.DirectionUp || k.key == Key.PageUp || k.key == (if (rtl) Key.DirectionRight else Key.DirectionLeft)) -> { page(-1); true }
            k.key == Key.DirectionDown || k.key == Key.PageDown || k.key == Key.Spacebar -> { by(1f); true }
            k.key == Key.DirectionUp || k.key == Key.PageUp -> { by(-1f); true }
            k.key == Key.DirectionRight -> { if (next != null) go(r.index + 1); true }
            k.key == Key.DirectionLeft -> { if (before != null) go(r.index - 1); true }
            else -> false
        }
    }) {
        val got = text
        when {
            error != null -> Column(Modifier.align(Alignment.Center).padding(32.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                Txt(error!!, type.body.copy(color = ink), maxLines = 4)
                Button(tr("Try again"), null, Look.Primary) { attempt++ }
            }
            got == null -> Busy(Modifier.align(Alignment.Center))
            got.isEmpty() -> Txt(tr("This chapter has no words"), type.body.copy(color = ink), Modifier.align(Alignment.Center))
            paged -> Box(tint) {
                val said = (got.firstOrNull() as? Passage.Text)?.text?.contains(chapter.label, ignoreCase = true) == true
                BookPagesView(got, r.title.name, chapter.label.takeIf { !said }, words, heading, p.bookGapDp.dp, ink,
                    start = { mark ?: ((startWithin * count).toInt().coerceIn(0, count - 1) to startChar) }, atEnd = openAtEnd, turns = turns, next = next, spot = spot, drawn = ::drawn,
                    onAt = { a, c, last -> mark = a to c; bookWithin = if (last) 1f else ((a + c.toFloat() / ((got.getOrNull(a) as? Passage.Text)?.text?.length ?: 1).coerceAtLeast(1)) / count).coerceIn(0f, 1f) },
                    zones = p.bookTapZones, onMove = { if (!panel && !jumping) shown = false }, onTap = { shown = !shown; if (!shown) panel = false },
                    onBefore = { if (before != null) go(r.index - 1, atEnd = true) }, onNext = { if (next != null) go(r.index + 1) },
                    onReadFrom = { i -> spot = i to 0; aloud = true; restart++ }, chosen = chosen, endBlock = ending)
            }
            // Held, words are chosen, to copy or keep a bookmark at (their own bar, over them).
            else -> Choosable(chosen) { LazyColumn(
                // A colour over the page, as a night light, as chosen.
                // A tap where the person chose goes a screen up or down, as the arrows do; elsewhere it shows the bars.
                // Words chosen, a tap lets go of them first.
                tint.then(chosen.watch()).pointerInput(p.bookTapZones) { detectTapGestures { o -> if (!chosen.tapLetsGo()) p.bookTapZones.at(o.x / size.width, o.y / size.height).let { if (it != 0) by(it.toFloat()) else { shown = !shown; if (!shown) panel = false } } } }
                .padding(bottom = p.ambience.clock.room()).scrollBar(list).padding(vertical = endRoom), list, PaddingValues(horizontal = sideRoom, vertical = 0.dp), horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                item(key = "top") {
                    Column(Modifier.widthIn(max = p.bookWide.dp).fillMaxWidth().clearOfTop().padding(top = 72.dp, bottom = 26.dp)) {
                        Txt(r.title.name, type.small.copy(color = ink.copy(alpha = .6f)), maxLines = 2)
                        // Where the site begins with the chapter's name itself, it isn't said twice.
                        val said = (got.firstOrNull() as? Passage.Text)?.text?.contains(chapter.label, ignoreCase = true) == true
                        if (!said) Txt(chapter.label, words.copy(fontSize = (p.bookSize * 1.35f).sp, lineHeight = (p.bookSize * 1.8f).sp, fontWeight = FontWeight.Bold), Modifier.padding(top = 6.dp), 3)
                    }
                }
                itemsIndexed(got, key = { i, _ -> i }) { i, x ->
                    // While it is read aloud, a paragraph tapped is read from.
                    val m = Modifier.widthIn(max = p.bookWide.dp).fillMaxWidth().padding(bottom = p.bookGapDp.dp)
                        .then(if (spot != null) Modifier.pointerInput(i) { detectTapGestures { spot = i to 0; aloud = true; restart++ } } else Modifier)
                    when (x) {
                        is Passage.Text -> {
                            androidx.compose.foundation.text.BasicText(drawn(i), m.then(chosen.place(0, i)), if (x.heading) heading else words)
                        }
                        is Passage.Picture -> AsyncImage(x.url, null, m, contentScale = ContentScale.FillWidth)
                    }
                }
                item(key = "end") {
                    Box(Modifier.widthIn(max = p.bookWide.dp).fillMaxWidth().padding(top = 30.dp, bottom = 140.dp).navigationBarsPadding()) { ending() }
                }
            } }
        }
        // Over the page, under all that opens over it.
        if (error == null && !got.isNullOrEmpty()) MovingBackground(store)
        // The time and the battery: beside the page's own number, or scrolled, how much is read between them, under the words or over them.
        if (error == null && !got.isNullOrEmpty()) ReadingFoot(p.ambience.clock, ink, p.bookTint.over(paper, p.bookTintStrength), said = !shown && !panel, Modifier.align(Alignment.BottomCenter),
            fade = true, sides = maxOf(24.dp, sideRoom), high = if (paged) 30.dp else 26.dp, above = if (paged) 6.dp + endRoom else 0.dp, plain = paged) { if (paged) null else tr("{1}%", (within * 100).toInt()) }
        if (short) MemoryShortBar(Modifier.align(Alignment.TopCenter), { google = true }, { again++ })
        // Over words chosen: the pens (another colour, or the one they have, which takes it away), and what they mean, are called or say. Where which words can't be told, a bookmark at their paragraph.
        if (chosen.bar != null || chosen.card != null) WordsChosen(store, nav, r.title, chosen, origin, got.orEmpty(), raw, lang, terms, plain = into == null, pens = if (count > 0) ChosenPens(marks, ::here) { if (paged) turns.page() else 0 } else null)
        // Over the bars, as high as they are: the way back from a jump, and reading aloud's own small bar (over the words without them).
        var barsHigh by remember { mutableIntStateOf(0) }
        Column(Modifier.align(Alignment.BottomCenter).onFocusChanged { midIn = it.hasFocus }
            .then(if (shown) Modifier.padding(bottom = with(density) { barsHigh.toDp() } + 14.dp) else Modifier.navigationBarsPadding().padding(bottom = if (p.ambience.clock.on) 40.dp else 22.dp)), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            val from = back
            if (shown && from != null) Row(Modifier.pressable(20.dp) { goBack(); if (store.platform.keyed) toBar++ }
                .smokeGlass(RoundedCornerShape(20.dp), Color(0xE6000000), PAGE_VEIL).padding(start = 12.dp, end = 16.dp, top = 9.dp, bottom = 9.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(Icons.back, 16.dp, Ink.glow)
                Txt(if (paged) tr("Back to page {1}", turns.spreadOf(from.place) * turns.per + 1) else tr("Back to {1}%", from.percent ?: (from.place.at * 100 / count.coerceAtLeast(1))), type.small.copy(color = Color.White))
            }
            // Reading aloud: its own small bar.
            if (voice != null && (aloud || spot != null)) Row(
                Modifier.smokeGlass(RoundedCornerShape(26.dp), Color(0xF0000000), PAGE_VEIL).padding(horizontal = 8.dp, vertical = 4.dp),
                Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
            ) {
                PlayerKey(if (aloud) Icons.pause else Icons.play, if (aloud) tr("Pause") else tr("Read aloud"), 44, Color.White) { aloud = !aloud }
                val rates = listOf(.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
                Box(Modifier.pressable(16.dp) { store.setPrefs { it.copy(bookRate = rates[(rates.indexOf(it.bookRate) + 1) % rates.size]) }; if (aloud) restart++ }
                    .background(Color.White.copy(alpha = .14f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 7.dp)) { Txt(speedLabel(p.bookRate), type.small.copy(color = Color.White)) }
                val chosen = voiceFor(voices, p.bookVoices[lang], lang, store.platform.language)
                Box(Modifier.pressable(16.dp) { chooseVoice(store, nav, voice, lang, voices, reading = aloud) { if (aloud) restart++ } }
                    .background(Color.White.copy(alpha = .14f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 7.dp)) {
                    Txt(voices.firstOrNull { it.id == chosen }?.name ?: tr("Voice"), type.small.copy(color = Color.White))
                }
                if ((voice.canGoOnline || voice.recordsAtOnce > 0) && count > 0) PlayerKey(Icons.download, tr("Save as audio"), 44, Color.White) { saveAudio() }
                PlayerKey(Icons.close, tr("Stop reading aloud"), 44, Color.White) { aloud = false; spot = null; word = null }
            }
        }
        if (shown) {
            Column(Modifier.fillMaxWidth().onFocusChanged { topIn = it.hasFocus }) {
            Row(Modifier.fillMaxWidth().smokeGlass(RectangleShape, Color(0xE6000000), PAGE_VEIL, rim = false).clearOfTop().padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                BackKey(nav)
                // The chapter's name opens the list of them, to go to any.
                Box(Modifier.weight(1f)) { Row(Modifier.focusRequester(barFirst).pressable(10.dp) {
                    nav.sheet = Sheet(tr("Chapters"), null, r.chapters.mapIndexed { i, c -> c.label to { go(i) } }, r.index, find = if (r.chapters.size > 12) tr("Search chapters") else null,
                        beside = glossaryBeside(store, nav, r.title).let { g -> (if (store.space != null) null else highlightsOf(store, nav, r.title, r.chapters, ::goTo))?.with(g) ?: g })
                }.padding(horizontal = 6.dp, vertical = 2.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f, fill = false)) {
                        Txt(r.title.name, type.label.copy(color = Color.White))
                        Txt(chapter.label, type.small.copy(color = Color.White.copy(alpha = .7f)))
                    }
                    Icon(Icons.down, 18.dp, Color.White.copy(alpha = .7f))
                } }
                // A bookmark at the paragraph at the top (lit where there is one), or taken away.
                if (count > 0) PlayerKey(Icons.bookmark, if (keptHere) tr("Remove bookmark") else tr("Bookmark"), 40, if (keptHere) Ink.glow else Color.White) { markHere(store, nav, here()) }
            }
            if (r.preview) ReaderPreview(r.title, chapter, nav, { if (store.platform.keyed) toBar++ }) { r.preview = false; opened(); if (count > 0) left(chapter, (within * WHOLE).toLong().coerceIn(1, WHOLE), WHOLE, within) }
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onFocusChanged { bottomIn = it.hasFocus }.onSizeChanged { barsHigh = it.height }.smokeGlass(RectangleShape, Color(0xE6000000), PAGE_VEIL, rim = false).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(2.dp)) {
                // Dimmed while the bar is held: the card over it says what is there.
                AmbienceBar(store, Modifier.padding(bottom = 6.dp).graphicsLayer { alpha = if (held.value != null) .25f else 1f })
                if (!text.isNullOrEmpty()) NovelBar(text, paged, turns, within, held, rtl, letters, store.bookmarks(r.title).map { it.second }.filter { it.data == chapter.data }, ::goTo)
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    PlayerKey(Icons.previous, tr("Chapter before"), 40, if (before != null) Color.White else Color.White.copy(alpha = .3f)) { go(r.index - 1) }
                    Box(Modifier.weight(1f)) { if (count > 0) NovelWhere(nav, paged, turns, within, held, ::goTo) }
                    if (auto) PlayerKey(Icons.pause, tr("Stop scrolling"), 40, Color.White) { auto = false }
                    if (voice != null) PlayerKey(if (aloud) Icons.pause else Icons.sound, if (aloud) tr("Pause") else tr("Read aloud"), 40, Color.White) { aloud = !aloud }
                    // The reader's settings, as the manga reader's: a gear.
                    PlayerKey(Icons.settings, tr("Reader settings"), 40, Color.White) { panel = true }
                    PlayerKey(PlayerIcons.translate, if (translating) tr("Translating…") else tr("Translate"), 40, if (into != null) Ink.glow else Color.White) { turnTranslate(store, nav, false) }
                    PlayerKey(Icons.next, tr("Next chapter"), 40, if (next != null) Color.White else Color.White.copy(alpha = .3f)) { go(r.index + 1) }
                }
            }
        }
        // Text: over everything, the page dimmed behind it. What starts moving or speaking closes it, to be seen.
        if (panel) NovelPanel(nav, lang, auto, { auto = it; if (it) { panel = false; shown = false } }, aloud, { aloud = it; if (it) { panel = false; shown = false } }, { if (aloud) restart++ }, onSave = if (count > 0) ({ panel = false; saveAudio() }) else null) { panel = false }
    }
}

/** What the bar over chosen words highlights with: this chapter's highlights where they are, a bookmark of a paragraph, and the page they are on. */
internal class ChosenPens(val marks: List<Pair<String, WordSpan>>, val here: (Int) -> Bookmark, val page: () -> Int)

/** Over words chosen in [shown]: their bar, or the card at them. [raw]: the chapter as its source has it, for the original's word of one chosen in a translation. */
@Composable
private fun WordsChosen(store: Store, nav: Nav, t: Title, chosen: ChosenWords, origin: androidx.compose.ui.geometry.Offset, shown: List<Passage>, raw: List<Passage>?, lang: String?, terms: List<Pair<String, Term>>, plain: Boolean, pens: ChosenPens?) {
    val span = chosen.span(shown)
    fun text(all: List<Passage>?, i: Int) = (all?.getOrNull(i) as? Passage.Text)?.text
    // A word, or a name of a few: not a sentence.
    val word = span?.takeIf { it.from.at == it.to.at }?.let { s -> text(shown, s.from.at)?.let { it.substring(s.from.char.coerceAtMost(it.length), s.to.char.coerceAtMost(it.length)) } }?.let(Dictionary::bare)?.takeIf { w -> w.isNotEmpty() && w.length <= TERM_MOST && w.count { it == ' ' } < 6 }
    // Held for the card, which the words are let go under when a field takes the focus.
    var last by remember(chosen) { mutableStateOf<Pair<String, WordSpan>?>(null) }
    val about = if (chosen.card != null) last else word?.let { it to span }
    /** The novel's word it is already: as the original has it, or as the person writes it. */
    val own = about?.first?.let { w -> terms.firstOrNull { it.second.word == w || it.second.said == w } ?: terms.firstOrNull { it.second.word.equals(w, ignoreCase = true) && it.second.word.none(Char::isUpperCase) } }
    fun add() {
        val (w, s) = about ?: return
        if (own != null) { nav.term = TermAsk(t, own.first, own.second, plain = plain); chosen.letGo(); return }
        val i = s.from.at; val now = text(shown, i); val was = text(raw, i).takeIf { raw?.size == shown.size }
        // Chosen in a translation: the original's sentence, for its own word to be pressed. A name written the same in both is known already.
        val sentence = if (was == null || now == null || was == now || was.contains(w)) null else {
            val k = sentences(now).indexOfLast { it.first <= s.from.char }.coerceAtLeast(0)
            sentences(was).getOrNull(sameSentence(shown[i], raw!![i], k))?.let { was.substring(it.first, it.last + 1).trim() } ?: was
        }
        nav.term = TermAsk(t, word = if (sentence == null) w else "", sentence = sentence, said = if (sentence == null) "" else w, plain = plain); chosen.letGo()
    }
    val into = wordsInto(store.prefs, lang)
    fun ask(translated: Boolean) {
        val at = chosen.spot ?: return
        last = word?.let { w -> span?.let { w to it } }
        val begins = span?.let { s -> text(shown, s.from.at)?.take(s.from.char)?.trimEnd()?.trimEnd('"', '\'', '“', '‘', '«', '(', '[', '-', '—')?.trimEnd()?.lastOrNull().let { it == null || it in ".!?…:。！？" } } == true
        chosen.card = WordAsk(at, if (translated) chosen.words() else word ?: return, begins, translated)
    }
    val under = pens?.let { p -> span?.let { s -> p.marks.filter { s in it.second }.map { it.first } } }.orEmpty()
    val pen = under.firstOrNull()?.let { store.bookmarked[it]?.mark?.pen }
    ChosenBar(chosen, origin, ChosenDoes(pen, pens?.let { p -> { c ->
        if (under.isNotEmpty() && c == pen) { under.forEach(store::removeBookmark); store.notice = tr("Highlight removed") }
        else if (under.isNotEmpty()) store.recolour(under, c)
        else if (span != null) highlightHere(store, nav, p.here(span.from.at).marked(span, shown, c), p.marks.filter { it.second in span }.map { it.first })
        else chosen.passage(p.page())?.let { markHere(store, nav, p.here(it)) }
        chosen.letGo()
    } }, define = if (word != null) ({ ask(false) }) else null, glossary = if (word != null) ::add else null, translate = if (into != null) ({ ask(true) }) else null))
    WordCard(chosen, origin, nav, lang, own?.second, ::add, if (about != null) ::add else null)
}

/** Where a novel was read before the bar was used: the place in its words, and scrolled, how far down it was, exactly. */
private class Left(val place: NovelPlace, val percent: Int?, val item: Int, val offset: Int = 0)

/** The bar along a novel's chapter: its pages, or scrolled, its hundredths; over it, held, what is written there. */
@Composable
private fun NovelBar(all: List<Passage>, paged: Boolean, turns: BookTurns, within: Float, held: MutableState<Int?>, backwards: Boolean, letters: FontFamily?, kept: List<Bookmark>, go: (Int) -> Unit) {
    val m = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
    if (!paged) PageBar((within * 100).toInt(), 101, backwards, held, kept.map { it.page * 100 / all.size }, tr("Go to page"), m, step = 5, card = { n -> PlaceCard("$n%", all, placeAt(all, n / 100f), letters) }, go = go)
    else if (turns.spreads > 1) PageBar(turns.at, turns.spreads, backwards, held, kept.map { turns.spreadOf(NovelPlace(it.page, 0)) }, tr("Go to page"), m,
        card = { n -> PlaceCard(tr("Page {1} of {2}", n * turns.per + 1, turns.pages.size), all, turns.begins(n), letters) }, go = go)
}

/** Under it, where that is, or where the bar is held: page by page, which of how many (pressed, the pages as a list), and scrolled, how much is read. */
@Composable
private fun NovelWhere(nav: Nav, paged: Boolean, turns: BookTurns, within: Float, held: MutableState<Int?>, go: (Int) -> Unit) {
    val style = LocalType.current.label.copy(color = Color.White)
    if (!paged || turns.pages.isEmpty()) Txt(tr("{1}% read", held.value ?: (within * 100).toInt()), style, Modifier.padding(horizontal = 6.dp, vertical = 4.dp), maxLines = 2)
    else Txt(tr("Page {1} of {2}", (held.value ?: turns.at) * turns.per + 1, turns.pages.size), style, Modifier.testTag("novel-page").pressable(10.dp) {
        nav.sheet = Sheet(tr("Go to page"), null, (0 until turns.spreads).map { s -> tr("Page {1}", s * turns.per + 1) to { go(s) } }, turns.at)
    }.padding(horizontal = 6.dp, vertical = 2.dp), maxLines = 2)
}

/**
 * The voices to read [lang] in, to choose from: Automatic (the best there is), each voice, the online ones on or off
 * (asked first: what is read is sent), and more from the system. One chosen is kept for every novel in the language, and
 * heard at once: where nothing is being read aloud, a sentence of its own; else [onChosen] goes on reading in it.
 */
fun chooseVoice(store: Store, nav: Nav, voice: Voice, lang: String, all: List<VoiceChoice>, reading: Boolean, onChosen: () -> Unit) {
    val mine = voicesFor(all, lang, store.platform.language)
    val chosen = voiceFor(all, store.prefs.bookVoices[lang], lang, store.platform.language)
    fun took(id: String?) {
        if (reading) return onChosen()
        store.scope.launch { runCatching { voice.say(phraseIn(lang, "This is how your novels will sound."), lang, store.prefs.bookRate, id) { _, _ -> } } }
    }
    fun again() = store.scope.launch { chooseVoice(store, nav, voice, lang, runCatching { voice.voices() }.getOrDefault(all), reading, onChosen) }
    val online = store.prefs.onlineVoices
    nav.sheet = Sheet(tr("Voice") + "  ·  " + languageName(lang), tr("Kept for every novel in this language. More natural voices can be added in your system's settings, under spoken content or text to speech"),
        listOf(tr("Automatic") to { store.setPrefs { it.copy(bookVoices = it.bookVoices - lang) }; took(null) }) +
            mine.map { v -> voiceLabel(v) to { store.setPrefs { it.copy(bookVoices = it.bookVoices + (lang to v.id)) }; took(v.id) } } +
            listOfNotNull(
                if (!voice.canGoOnline) null else if (online) tr("Turn off online voices") to { store.setPrefs { it.copy(onlineVoices = false) }; voice.online = false; again(); Unit }
                else tr("Use online voices") to {
                    nav.sheet = Sheet(tr("Use online voices?"), tr("What is read aloud is sent to Microsoft, which turns it into speech, as Edge's Read aloud does. It needs a connection; without one, this device's own voice reads."),
                        listOf(tr("Leave it off") to {}, tr("Turn on") to { store.setPrefs { it.copy(onlineVoices = true) }; voice.online = true; again(); Unit }))
                },
                tr("Get more voices") to { if (!voice.more()) store.notice = tr("Add voices in this device's settings, under text to speech") },
            ),
        if (store.prefs.bookVoices[lang] == null) 0 else 1 + mine.indexOfFirst { it.id == chosen })
}

/** "Ava · Female · Premium · en-US": what the system says of it. */
fun voiceLabel(v: VoiceChoice) = listOfNotNull(v.name, v.female?.let { if (it) tr("Female") else tr("Male") }, when (v.quality) { 3 -> tr("Online"); 2 -> tr("Premium"); 1 -> tr("Enhanced"); else -> null }, v.language.replace('_', '-')).joinToString("  ·  ")


/**
 * The sentence of [now] that is as far into it as sentence [k] was into [was]: the same passage, translated (or back to the
 * original), may be cut into more or fewer sentences.
 */
internal fun sameSentence(was: Passage?, now: Passage?, k: Int): Int {
    val a = (was as? Passage.Text)?.text?.let(::sentences)?.size ?: return 0
    val b = (now as? Passage.Text)?.text?.let(::sentences)?.size ?: return 0
    if (a == b || a <= 1 || b == 0) return k.coerceIn(0, (b - 1).coerceAtLeast(0))
    return (k * b / a).coerceIn(0, b - 1)
}

/** Over a chapter the model on this device couldn't translate, its memory taken by other apps just then: Google for it, or again. */
@Composable
internal fun MemoryShortBar(modifier: Modifier, google: () -> Unit, again: () -> Unit) {
    val type = LocalType.current
    Column(modifier.statusBarsPadding().padding(top = 64.dp, start = 14.dp, end = 14.dp).widthIn(max = 560.dp).fillMaxWidth()
        .background(Ink.raised, RoundedCornerShape(20.dp)).border(1.dp, Ink.line, RoundedCornerShape(20.dp)).padding(16.dp)) {
        Txt(tr("Not enough memory free to translate here"), type.label.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), maxLines = 2)
        Txt(tr("Closing other apps frees it. Or translate this chapter with Google instead."), type.small.copy(color = Ink.mute), Modifier.padding(top = 4.dp), 3)
        // Under each other where long words leave no room beside.
        androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(tr("Google for this chapter"), null, Look.Primary) { google() }
            Button(tr("Try again"), null) { again() }
        }
    }
}
