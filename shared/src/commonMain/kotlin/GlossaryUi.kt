package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException

/* A novel's glossary as it is seen: beside its chapters in the reader and on its page, a word of it written, and the card at a word chosen. */

/** What a word does, in a few words, at its line's end. */
private fun Term.does() = when (way) { TermWay.Say -> said; TermWay.Keep -> tr("Kept as it is"); TermWay.Note -> null }

/** [t]'s words as a list: a new one, each of them (pressed, changed), and whether they are put on its own pages too. */
private fun LazyListScope.glossaryLines(store: Store, nav: Nav, t: Title, first: FocusRequester, close: () -> Unit) {
    val all = store.terms(t)
    item(key = "add") { MenuCard(listOf(MenuRow(tr("Add a word"), Icons.plus, focus = first) { close(); nav.term = TermAsk(t) })) }
    if (all.isEmpty()) item(key = "none") { Txt(tr("Names and words of this novel, always written your way in its translation, whichever chapter they are in."), LocalType.current.small, Modifier.padding(horizontal = 4.dp, vertical = 6.dp), 6) }
    items(all, key = { it.first }) { (k, x) -> Box(Modifier.testTag("term")) { MenuCard(listOf(MenuRow(x.word, if (x.way == TermWay.Note) Icons.edit else if (x.way == TermWay.Keep) Icons.lock else Icons.translate, note = x.note.ifEmpty { null }, value = x.does(), opens = true) { close(); nav.term = TermAsk(t, k, x) })) } }
    if (all.any { it.second.way == TermWay.Say }) item(key = "swap") { SwapLine(store, t) }
}
/** Whether a novel's words are changed in what isn't translated here. */
@Composable
private fun SwapLine(store: Store, t: Title) = MenuCard(listOf(MenuRow(tr("Also in chapters not translated here"), Icons.book, note = tr("Your words are put in the place of the original's as you read."), toggle = store.swapsTerms(t)) { store.swapTerms(t, !store.swapsTerms(t)) }))

/** The glossary beside a novel's chapters in the reader. */
internal fun glossaryBeside(store: Store, nav: Nav, t: Title) = SheetBeside(tr("Chapters"), tr("Glossary")) { first, close -> glossaryLines(store, nav, t, first, close) }

/** The glossary from the novel's own page. */
@Composable
fun BoxScope.GlossaryPanel(t: Title, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    fun close() { if (nav.glossaryOf == t) { nav.glossaryOf = null; nav.closedSheet++ } }
    val first = remember { FocusRequester() }
    // Back from a word written, to its list again.
    LaunchedEffect(nav.term == null) { if (nav.term == null) first.take() }
    Panel(::close, slide, nav.glossaryOf == t) {
        Txt(tr("Glossary"), type.title, Modifier.padding(horizontal = 24.dp))
        Txt(t.name, type.small, Modifier.padding(horizontal = 24.dp), 2)
        val along = rememberLazyListState()
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollBar(along), along, PaddingValues(24.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { glossaryLines(store, nav, t, first) {} }
    }
}

/**
 * A word being written into [title]'s glossary, or [term] changed (kept by [key]). [word]: the original's, chosen; [sentence]: chosen in a
 * translation, the original's sentence, to press the word in, and [said], what it was there. [plain]: read as it is, not translated.
 */
class TermAsk(val title: Title, val key: String? = null, val term: Term? = null, val word: String = "", val sentence: String? = null, val said: String = "", val plain: Boolean = false)

@Composable
fun BoxScope.TermPanel(a: TermAsk, nav: Nav, slide: Modifier) {
    val store = LocalStore.current; val type = LocalType.current
    fun close() { if (nav.term == a) { nav.term = null; nav.closedSheet++ } }
    fun field(x: String) = TextFieldState().apply { if (x.isNotEmpty()) setTextAndPlaceCursorAtEnd(x) }
    val word = remember { field(a.term?.word ?: a.word) }; val said = remember { field(a.term?.said ?: a.said) }; val note = remember { field(a.term?.note.orEmpty()) }
    var way by remember { mutableStateOf(a.term?.way ?: TermWay.Say) }
    val inWord = remember { FocusRequester() }; val inSaid = remember { FocusRequester() }
    // On a sentence to press a word of, nothing is typed yet: no keyboard over it.
    LaunchedEffect(Unit) { if (a.sentence == null || store.platform.keyed) (if (word.text.isEmpty()) inWord else inSaid).take() }
    val ready = word.text.isNotBlank() && (way != TermWay.Say || said.text.isNotBlank()) && (way != TermWay.Note || note.text.isNotBlank())
    fun done() {
        if (!ready) return
        store.keepTerm(a.title, Term(word.text.toString(), way, if (way == TermWay.Say) said.text.toString() else "", note.text.toString()), a.key)
        store.notice = if (a.key == null) tr("Added to the glossary") else tr("Saved"); close()
    }
    Panel(::close, slide, nav.term == a) {
        val side = Modifier.padding(horizontal = 24.dp).fillMaxWidth()
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).focusGroup(), Arrangement.spacedBy(12.dp)) {
            Txt(if (a.key == null) tr("Add a word") else tr("Glossary"), type.title, side)
            Txt(a.title.name, type.small, side, 2)
            a.sentence?.let { s ->
                Txt(tr("Press the word it was in the original"), type.label, side, 3)
                Sentence(s, side) { word.setTextAndPlaceCursorAtEnd(it) }
            }
            Field(word, tr("As the original writes it"), side.focusRequester(inWord).testTag("term-word"), ImeAction.Next, ground = Ink.line, label = tr("In the original")) { if (way == TermWay.Say) runCatching { inSaid.requestFocus() } }
            SwitchLine(TermWay.entries.map { it.label }, way.ordinal, side, 42.dp, ground = Ink.line) { way = TermWay.entries[it] }
            if (way == TermWay.Say) Field(said, tr("Write it as"), side.focusRequester(inSaid).testTag("term-said"), ImeAction.Done, ground = Ink.line, label = tr("Write it as")) { done() }
            Field(note, tr("Who or what it is"), side.testTag("term-note"), ImeAction.Done, ground = Ink.line, label = tr("Note")) { done() }
            // Read untranslated, a word is changed only with this on: said here, else nothing would seem to come of it.
            if (way == TermWay.Say && a.plain) Box(side) { SwapLine(store, a.title) }
        }
        // Always in sight, however long the rest.
        Column(side, Arrangement.spacedBy(10.dp)) {
            Button(if (a.key == null) tr("Add") else tr("Save"), null, Look.Primary, Modifier.fillMaxWidth(), enabled = ready) { done() }
            a.key?.let { k -> Button(tr("Remove from the glossary"), null, Look.Danger, Modifier.fillMaxWidth()) { store.removeTerm(k); close() } }
        }
    }
}

/** The parts of a sentence that can be pressed: its words, or its characters where words have no spaces between them; and what is between. */
internal fun tokens(text: String): List<IntRange> {
    val out = ArrayList<IntRange>(); var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c.isWhitespace()) { i++; continue }
        if (c in '\u2E80'..'\u9FFF' || c in '\uF900'..'\uFAFF') { out += i..i; i++; continue }
        val from = i; while (i < text.length && !text[i].isWhitespace() && !(text[i] in '\u2E80'..'\u9FFF' || text[i] in '\uF900'..'\uFAFF')) i++
        out += from until i
    }
    return out
}
/** The original's sentence: a word pressed is chosen, another after it makes it a name of several. */
@Composable
private fun Sentence(text: String, modifier: Modifier, pick: (String) -> Unit) {
    val type = LocalType.current; val parts = remember(text) { tokens(text) }; var on by remember { mutableStateOf<IntRange?>(null) }
    // Its words the way they are read: an English sentence from the left in an Arabic app.
    val way = if (text.firstOrNull { it.isLetter() }.let { it != null && (it in '\u0590'..'\u08FF' || it in '\uFB1D'..'\uFEFC') }) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides way) { FlowRow(modifier.background(Ink.lineAt(.45f), RoundedCornerShape(14.dp)).padding(8.dp).focusGroup()) {
        parts.forEachIndexed { i, r ->
            val lit = on?.contains(i) == true
            Box(Modifier.testTag("token").pressable(8.dp) {
                val was = on
                val wide = if (was == null || i in was) i..i else minOf(i, was.first)..maxOf(i, was.last)
                fun words(x: IntRange) = Dictionary.bare(text.substring(parts[x.first].first, parts[x.last].last + 1))
                on = if (words(wide).length <= TERM_MOST) wide else i..i
                pick(words(on!!))
            }.background(if (lit) Ink.pandan else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(8.dp)).padding(horizontal = if (r.first == r.last) 3.dp else 5.dp, vertical = 5.dp)) {
                Txt(text.substring(r.first, r.last + 1), type.body.copy(color = if (lit) Ink.on else Ink.ivory))
            }
        }
    } }
}

/** A word asked about, or words to be [translated]: [at] in the window; [begins]: at a sentence's start. */
class WordAsk(val at: Rect, val words: String, val begins: Boolean = false, val translated: Boolean = false)

/** What words of a page in [lang] are translated into: the language novels are read in, else the app's, else English: the first the page isn't in already. */
internal fun wordsInto(p: Prefs, lang: String?) = listOf(translateTarget(p), Lang.code, "en").firstOrNull { it != lang }

/**
 * The card at words chosen in a novel: what one means, or they translated, into the language on its foot, where another is chosen. [lang]: the
 * page's own. [own]: the person's word for it in the novel's glossary, shown first; [change] opens it, [add] puts a new one there.
 */
@Composable
internal fun WordCard(chosen: ChosenWords, origin: Offset, nav: Nav, lang: String?, own: Term?, change: () -> Unit, add: (() -> Unit)?) {
    val ask = chosen.card ?: return
    val store = LocalStore.current; val type = LocalType.current; val p = store.platform
    p.BackHandler(true) { chosen.letGo() }
    // The page's language as the words were chosen: a chapter read translated turns into the language chosen here, and these words don't.
    val spoken = remember(ask) { lang }
    val to = translateTarget(store.prefs); val into = wordsInto(store.prefs, spoken)
    var looks by remember(ask) { mutableStateOf(own == null || ask.translated) }
    var translates by remember(ask) { mutableStateOf(ask.translated) }
    var again by remember(ask) { mutableIntStateOf(0) }
    var found by remember(ask) { mutableStateOf<WordMeaning?>(null) }
    var said by remember(ask, to) { mutableStateOf<WordMeaning?>(null) }
    var none by remember(ask) { mutableStateOf(false) }; var failed by remember(ask, to, into) { mutableStateOf(false) }
    // The meaning is there, in English still: the language chosen couldn't be had.
    var unsaid by remember(ask, to) { mutableStateOf(false) }
    var english by remember(ask, to) { mutableStateOf(false) }
    var words by remember(ask, into) { mutableStateOf<String?>(null) }
    val keeps = store.space == null
    LaunchedEffect(ask, looks, translates, again, to, into) {
        if (!looks) return@LaunchedEffect
        failed = false; unsaid = false
        try {
            if (translates) { if (into == null) words = ask.words else if (words == null) { val flat = ask.words.split('\n').filter { it.isNotBlank() }.map { it.take(1500) }.take(12)
                words = translateAll(p, flat, into, fromAsWritten(spoken, flat))?.joinToString("\n\n"); failed = words == null }; return@LaunchedEffect }
            val m = found ?: Dictionary.find(p, ask.words, spoken, ask.begins, keeps).also { found = it }
            if (said == null && to != "en") { said = runCatching { Dictionary.into(p, m, to, keeps) }.onFailure { if (it is CancellationException) throw it }.getOrNull(); unsaid = said == null }
        } catch (e: CancellationException) { throw e } catch (_: NoSuchWord) { none = true } catch (_: Throwable) { failed = true }
    }
    @Composable fun key(label: String, tag: String, main: Boolean = false, run: () -> Unit) = Box(Modifier.testTag(tag).pressable(17.dp) { run() }.background(if (main) Ink.pandan else Ink.line, RoundedCornerShape(17.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) { Txt(label, type.label.copy(color = if (main) Ink.on else Ink.ivory), maxLines = 1) }
    Column(Modifier.layout { m, c ->
        val edge = 12.dp.roundToPx(); val gap = 14.dp.roundToPx(); val r = ask.at.translate(-origin)
        // Under the words, where they and it can both be read; over them where there is more room there.
        val top = 48.dp.roundToPx(); val under = c.maxHeight - r.bottom.toInt() - gap - 28.dp.roundToPx(); val over = r.top.toInt() - gap - top
        val high = minOf(400.dp.roundToPx(), maxOf(under, over)).coerceIn(minOf(180.dp.roundToPx(), c.maxHeight), c.maxHeight)
        val b = m.measure(c.copy(minWidth = 0, minHeight = 0, maxWidth = minOf(360.dp.roundToPx(), c.maxWidth - 2 * edge).coerceAtLeast(0), maxHeight = high))
        layout(c.maxWidth, c.maxHeight) {
            val x = (r.center.x.toInt() - b.width / 2).coerceIn(edge, (c.maxWidth - b.width - edge).coerceAtLeast(edge))
            val y = if (b.height <= under || under >= over) r.bottom.toInt() + gap else r.top.toInt() - gap - b.height
            b.place(x, y.coerceIn(0, (c.maxHeight - b.height - edge).coerceAtLeast(0)))
        }
    }.testTag("word-card").widthIn(min = 260.dp).pointerInput(Unit) { detectTapGestures { } }.solidFloating(RoundedCornerShape(20.dp)).padding(16.dp), Arrangement.spacedBy(10.dp)) {
        val m = found; val shown = if (english) m else said ?: m
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt(if (translates) ask.words else if (looks && m != null) m.word else Dictionary.bare(ask.words), if (translates) type.small else type.title.copy(fontSize = 22.sp), maxLines = 2)
                if (looks && !translates && m?.of != null) Txt(tr("{1} is a form of it", m.of), type.small, maxLines = 2)
            }
            Box(Modifier.pressable(16.dp) { chosen.letGo() }.size(32.dp), Alignment.Center) { Icon(Icons.close, 18.dp, Ink.mute) }
        }
        Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            when {
                !looks -> own?.let { t ->
                    Txt(tr("In your glossary"), type.small.copy(color = Ink.pandan))
                    if (t.way == TermWay.Say) Txt(t.word + "  →  " + t.said, type.label, maxLines = 3) else if (t.way == TermWay.Keep) Txt(tr("Kept as it is"), type.label, maxLines = 2)
                    if (t.note.isNotEmpty()) Txt(t.note, type.body.copy(color = Ink.ivory), maxLines = 12)
                }
                failed -> Txt(if (translates) tr("Couldn't be translated just now") else tr("The dictionary couldn't be reached"), type.body, maxLines = 4)
                translates -> words?.let { Txt(it, type.body.copy(color = Ink.ivory, textDirection = TextDirection.Content), Modifier.fillMaxWidth(), 200) } ?: Busy(Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp))
                none -> Txt(tr("Not in the dictionary. A name, or a word of this novel's own?"), type.body, maxLines = 4)
                shown == null -> Busy(Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp))
                else -> {
                    // English under another language's name is never left unexplained: it is being translated, or couldn't be.
                    if (said == null && to != "en") Txt(if (unsaid) tr("Couldn't be translated just now") else tr("Translating…"), type.small.copy(color = Ink.pandan), Modifier.testTag("card-saying"), 2)
                    shown.kinds.forEach { k -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (k.name.isNotEmpty()) Txt(k.name, type.small.copy(fontStyle = FontStyle.Italic, fontWeight = FontWeight.SemiBold))
                        k.says.forEachIndexed { i, s -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { if (k.says.size > 1) Txt("${i + 1}", type.small, Modifier.padding(top = 2.dp)); Txt(s, type.body.copy(color = Ink.ivory, textDirection = TextDirection.Content), Modifier.weight(1f), 10) } }
                    } }
                }
            }
        }
        // Whose words these are, and where all of them are read; what it was translated from; the language it is in, pressed for another.
        if (looks && (translates || m != null)) FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
            if (!translates && m != null) Box(Modifier.pressable(8.dp) { p.openPage(m.page) }.padding(vertical = 3.dp)) { Txt(listOf("Wiktionary", m.tongue).filter { it.isNotEmpty() }.joinToString(" · "), type.small.copy(color = Ink.pandan)) }
            if (!translates && said != null && said != m) Box(Modifier.testTag("card-english").pressable(8.dp) { english = !english }.padding(vertical = 3.dp)) { Txt(if (english) tr("Show translated") else tr("Show in English"), type.small.copy(color = Ink.pandan)) }
            val name = translateLanguages[if (translates) into ?: to else to].orEmpty(); val does = tr("Translate into")
            Row(Modifier.testTag("card-language").semantics { contentDescription = "$does: $name" }.pressable(8.dp) { chooseTarget(store, nav) }.padding(vertical = 3.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Txt(name, type.small.copy(color = Ink.pandan), maxLines = 1); Icon(Icons.down, 12.dp, Ink.pandan)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!looks) { key(tr("Change"), "card-change", true, change); key(tr("Look it up"), "card-look") { looks = true } }
            else {
                if (failed || unsaid && !translates) key(tr("Try again"), "card-again", true) { again++ }
                if (translates && words != null) key(tr("Copy"), "card-copy") { if (p.copy(words!!)) store.notice = tr("Copied") }
                if (!translates && into != null) key(tr("Translate"), "card-translate") { translates = true }
                if (own != null) key(tr("Change"), "card-change", run = change) else if (add != null) key(tr("Add to glossary"), "card-add", none, add)
            }
        }
    }
}
