package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp

/*
 * Highlights (GitHub issue 64): words chosen in a novel, marked as with a pen. Each is a bookmark that knows its words
 * ([Bookmark.mark]), so it is with them on the title's page and in the Library, syncs and is backed up, and can have a note.
 * All of a novel's are beside its chapters, from the name in the reader's bar.
 */

/** A highlight's colour (Lims, Discord): the first is what all were before there were more. Kept by its [key]. */
enum class Pen(val key: String, val word: String, val color: Color) {
    Orange("", "Orange", Hue.orange), Yellow("yellow", "Yellow", Color(0xFFFFD84A)), Green("green", "Green", Hue.green), Blue("blue", "Blue", Hue.blue), Pink("pink", "Pink", Hue.pink), Violet("violet", "Violet", Hue.violet);
    val label get() = tr(word)
    /** Under the words: the same on every paper, and not the accent, which is what is chosen or read aloud. */
    val ink get() = color.copy(alpha = .38f)
    companion object { fun of(key: String) = entries.firstOrNull { it.key == key } ?: Orange }
}
val MarkedWords.pen get() = Pen.of(ink)
/** The longest words a highlight keeps to be shown by, and found again by; all of it is lit however long. */
internal const val HIGHLIGHT_WORDS_MOST = 1000
/** What a passage's words drawn are told by ([ChosenWords.span]): "passage:its first character drawn:how many". */
internal const val DRAWN_WORDS = "drawn"

/** Words from [from] up to [to] (past the last of them), over one paragraph or several. */
internal data class WordSpan(val from: NovelPlace, val to: NovelPlace) { operator fun contains(o: WordSpan) = from <= o.from && o.to <= to }

/** [words] as they are highlighted on the page. */
internal fun highlighted(words: String, pen: Pen = Pen.Orange) = AnnotatedString(words, SpanStyle(background = pen.ink))

/** This bookmark of a paragraph as [span]'s words in [all] highlighted with [pen]. */
internal fun Bookmark.marked(span: WordSpan, all: List<Passage>, pen: Pen = Pen.Orange) = copy(mark = MarkedWords(span.from.char, span.to.at, span.to.char, pen.key), words = (span.from.at..span.to.at).mapNotNull { i ->
    (all.getOrNull(i) as? Passage.Text)?.text?.let { it.substring(if (i == span.from.at) span.from.char.coerceAtMost(it.length) else 0, if (i == span.to.at) span.to.char.coerceAtMost(it.length) else it.length) }
}.joinToString("\n").take(HIGHLIGHT_WORDS_MOST))

/**
 * Where [b]'s words are in [all]: where they were, or in the paragraph nearest it that has them, where the site's page has changed
 * since. Null where they aren't there (the chapter translated, or the original of words highlighted in a translation).
 */
internal fun spanOf(b: Bookmark, all: List<Passage>): WordSpan? {
    val m = b.mark ?: return null
    val head = b.words?.substringBefore('\n')?.takeIf { it.isNotBlank() } ?: return null
    fun words(i: Int) = (all.getOrNull(i) as? Passage.Text)?.text
    var at = b.page; var from = m.from
    if (words(at)?.startsWith(head, from) != true) {
        // A word or two are in too many places to be told by.
        if (head.length < 12) return null
        at = all.indices.sortedBy { kotlin.math.abs(it - b.page) }.firstOrNull { words(it)?.contains(head) == true } ?: return null
        from = words(at)!!.indexOf(head)
    }
    val last = (m.last + at - b.page).coerceIn(at, all.lastIndex)
    val to = (if (last == at) m.to + from - m.from else m.to).coerceAtMost(words(last)?.length ?: 0)
    return WordSpan(NovelPlace(at, from), NovelPlace(last, to)).takeIf { it.from < it.to }
}

/** Characters of a paragraph lit with one [pen]. */
internal data class Lit(val at: IntRange, val pen: Pen)
/**
 * Each paragraph's characters lit by [marks], the newest first: each character by one pen (two over each other would be darker there),
 * the newest's; those of a colour that meet as one.
 */
internal fun linesOf(marks: List<Pair<WordSpan, Pen>>, all: List<Passage>): Map<Int, List<Lit>> {
    val drawn = HashMap<Int, Array<Pen?>>()
    for ((s, pen) in marks.asReversed()) for (i in s.from.at..s.to.at) {
        val n = (all.getOrNull(i) as? Passage.Text)?.text?.length ?: continue
        val a = if (i == s.from.at) s.from.char else 0; val b = (if (i == s.to.at) s.to.char else n).coerceAtMost(n)
        if (b > a) drawn.getOrPut(i) { arrayOfNulls(n) }.fill(pen, a, b)
    }
    return drawn.mapValues { (_, chars) -> buildList { var i = 0; while (i < chars.size) { val pen = chars[i]; val from = i; while (i < chars.size && chars[i] == pen) i++; if (pen != null) add(Lit(from until i, pen)) } } }
}

/** Highlighted, in the place of those [over] it covers; said over the page, a press on it adding a note. */
internal fun highlightHere(store: Store, nav: Nav, b: Bookmark, over: List<String>) {
    val key = store.highlight(b, over) ?: return
    store.tell(tr("Highlighted. Press here to add a note"), Icons.bookmark) { nav.noting = key }
}

/** [t]'s highlights as the list beside its [chapters], in the order they are read: pressed, [go]es there; held, its note or taking it away. */
internal fun highlightsOf(store: Store, nav: Nav, t: Title, chapters: List<Episode>, go: (Bookmark) -> Unit): SheetBeside? {
    val order = chapters.withIndex().associate { it.value.data to it.index }
    val all = store.bookmarks(t).filter { it.second.mark != null }.sortedWith(compareBy({ order[it.second.data] ?: Int.MAX_VALUE }, { it.second.page }, { it.second.mark!!.from }))
    // A remote chooses no words: there is nothing to say of how.
    if (all.isEmpty() && store.platform.keyed) return null
    // Those of one colour, where there are several (a colour for names, another for what to look up).
    val pens = Pen.entries.filter { p -> all.any { it.second.mark!!.pen == p } }; var only by mutableStateOf<Pen?>(null)
    return SheetBeside(tr("Chapters"), tr("Highlights")) { first, close ->
        val shown = only.let { p -> if (p == null) all else all.filter { it.second.mark!!.pen == p } }
        if (pens.size > 1) item(key = "pens") { PenFilter(pens, only) { only = it } }
        if (all.isEmpty()) item { Txt(tr("No highlights yet. Choose words in a chapter, then press a colour."), LocalType.current.body, Modifier.padding(vertical = 14.dp), 5) }
        items(shown.size, key = { shown[it].first }) { i ->
            val (k, b) = shown[i]; val type = LocalType.current
            Column((if (i == 0) Modifier.focusRequester(first) else Modifier).fillMaxWidth().testTag("highlight").pressable(14.dp, onLong = { close(); bookmarkSheet(store, nav, k, b) { go(b) } }) { close(); go(b) }
                .background(Ink.lineAt(.45f), RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(6.dp)) {
                Txt(highlighted(b.words.orEmpty(), b.mark!!.pen), type.body.copy(color = Ink.ivory), maxLines = 5)
                if (b.note.isNotEmpty()) Txt(b.note, type.small.copy(color = Ink.ivory, fontStyle = FontStyle.Italic), maxLines = 3)
                Txt(bookmarkWhere(b).ifEmpty { dayText(localDay(b.at)) }, type.small, maxLines = 1)
            }
        }
    }
}

/** The colours highlights have, to see those of one: All, and a dot for each. */
@Composable
private fun PenFilter(pens: List<Pen>, only: Pen?, pick: (Pen?) -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    val type = LocalType.current
    Box(Modifier.testTag("pen-all").pressable(17.dp) { pick(null) }.background(if (only == null) Ink.pandan else Ink.line, RoundedCornerShape(17.dp)).heightIn(min = 34.dp).padding(horizontal = 15.dp), Alignment.Center) { Txt(tr("All"), type.label.copy(color = if (only == null) Ink.on else Ink.ivory)) }
    for (p in pens) Box(Modifier.testTag("pen-" + p.key.ifEmpty { "orange" }).semantics { contentDescription = p.label }.pressable(17.dp) { pick(if (only == p) null else p) }.size(34.dp), Alignment.Center) { PenDot(p, only == p, 24) }
}
/** A pen's dot, ticked where it is the one. */
@Composable
internal fun PenDot(pen: Pen, on: Boolean, size: Int) = Box(Modifier.size(size.dp).background(pen.color, CircleShape), Alignment.Center) { if (on) Icon(Icons.check, (size * .62f).dp, Color(0xFF14110C)) }
