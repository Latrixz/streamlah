package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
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

/** The pen's colour, under the words: the same on every paper, and not the accent, which is what is chosen or read aloud. */
internal val HIGHLIGHT_INK get() = Hue.orange.copy(alpha = .38f)
/** The longest words a highlight keeps to be shown by, and found again by; all of it is lit however long. */
internal const val HIGHLIGHT_WORDS_MOST = 1000
/** What a passage's words drawn are told by ([ChosenWords.span]): "passage:its first character drawn:how many". */
internal const val DRAWN_WORDS = "drawn"

/** Words from [from] up to [to] (past the last of them), over one paragraph or several. */
internal data class WordSpan(val from: NovelPlace, val to: NovelPlace) { operator fun contains(o: WordSpan) = from <= o.from && o.to <= to }

/** [words] as they are highlighted on the page. */
internal fun highlighted(words: String) = AnnotatedString(words, SpanStyle(background = HIGHLIGHT_INK))

/** This bookmark of a paragraph as [span]'s words in [all] highlighted. */
internal fun Bookmark.marked(span: WordSpan, all: List<Passage>) = copy(mark = MarkedWords(span.from.char, span.to.at, span.to.char), words = (span.from.at..span.to.at).mapNotNull { i ->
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

/** Each paragraph's characters lit by [spans], those that meet as one (two over each other would be darker there). */
internal fun linesOf(spans: List<WordSpan>, all: List<Passage>): Map<Int, List<IntRange>> = spans.flatMap { s -> (s.from.at..s.to.at).mapNotNull { i ->
    val n = (all.getOrNull(i) as? Passage.Text)?.text?.length ?: return@mapNotNull null
    val a = if (i == s.from.at) s.from.char else 0; val b = (if (i == s.to.at) s.to.char else n).coerceAtMost(n)
    if (b > a) i to (a until b) else null
} }.groupBy({ it.first }, { it.second }).mapValues { (_, rs) -> rs.sortedBy { it.first }.fold(emptyList()) { out, r ->
    val l = out.lastOrNull()
    if (l != null && r.first <= l.last + 1) out.dropLast(1) + listOf(l.first..maxOf(l.last, r.last)) else out + listOf(r)
} }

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
    return SheetBeside(tr("Chapters"), tr("Highlights")) { first, close ->
        if (all.isEmpty()) item { Txt(tr("No highlights yet. Choose words in a chapter, then press Highlight."), LocalType.current.body, Modifier.padding(vertical = 14.dp), 5) }
        items(all.size, key = { all[it].first }) { i ->
            val (k, b) = all[i]; val type = LocalType.current
            Column((if (i == 0) Modifier.focusRequester(first) else Modifier).fillMaxWidth().testTag("highlight").pressable(14.dp, onLong = { close(); bookmarkSheet(store, nav, k, b) { go(b) } }) { close(); go(b) }
                .background(Ink.lineAt(.45f), RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(6.dp)) {
                Txt(highlighted(b.words.orEmpty()), type.body.copy(color = Ink.ivory), maxLines = 5)
                if (b.note.isNotEmpty()) Txt(b.note, type.small.copy(color = Ink.ivory, fontStyle = FontStyle.Italic), maxLines = 3)
                Txt(bookmarkWhere(b).ifEmpty { dayText(localDay(b.at)) }, type.small, maxLines = 1)
            }
        }
    }
}
