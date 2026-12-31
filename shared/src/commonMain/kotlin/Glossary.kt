package com.streamlah

import kotlinx.serialization.Serializable

/*
 * A novel's glossary (Lims, Discord): words of it and how the person wants them, a name written one way in every chapter
 * whatever the translator makes of it that time, or left as it is; or only a note of who that was. Each novel has its own,
 * which goes with it to another source, syncs and is backed up; a private space's is sealed in it.
 */

/** What is done with a glossary's word: written as the person says, left as the novel has it, or only noted. */
enum class TermWay(val word: String) { Say("Write it as"), Keep("Keep as it is"), Note("Note only"); val label get() = tr(word) }

/** A word of a novel ([word], as the original writes it), and what is done with it. With no word: whether the novel's words are put on its own pages too ([swap]). */
@Serializable data class Term(val word: String, val way: TermWay = TermWay.Say, val said: String = "", val note: String = "", val swap: Boolean = false, val at: Long = 0, val changed: Long = 0)

/** The longest word (or name of a few), and note, a glossary keeps. */
const val TERM_MOST = 60
const val TERM_NOTE_MOST = 300
/** The most [Saved.glossary] keeps, of all novels: the last changed. */
const val TERMS_MOST = 5000

/** Where a word is within its novel's glossary; [SWAPS] for its switch. */
fun termPlace(word: String) = if (word.isEmpty()) SWAPS else md5(word).take(12)
const val SWAPS = "swap"

/** Scripts written with no spaces between words, or with endings joined on (Korean): a word there is its letters, wherever they are. */
private fun joined(c: Char) = c in '\u0E00'..'\u0EFF' || c in '\u1000'..'\u109F' || c in '\u1780'..'\u17FF' || c in '\u2E80'..'\uA4CF' || c in '\uAC00'..'\uD7AF' || c in '\uF900'..'\uFAFF' || c in '\u1100'..'\u11FF'
/** Part of a word that has spaces round it: a letter or digit, or the sign of a vowel on one (Hindi, Tamil). */
private fun wordy(c: Char) = !joined(c) && (c.isLetterOrDigit() || c.category == CharCategory.NON_SPACING_MARK || c.category == CharCategory.COMBINING_SPACING_MARK)

/** Marks a word is sent as, for the translator to put where the word goes: it takes one for a name. Of six tried with Google this came back whole most often, 246 times of 247 in fourteen languages; brackets it turned into its own. */
private fun markOf(n: Int) = "XQ${n}X"
private val marks = Regex("[Xx] ?[Qq] ?([0-9\u0660-\u0669\u06F0-\u06F9\u0966-\u096F\u1040-\u1049]{1,3}) ?[Xx]")
private fun numberOf(s: String) = s.fold(0) { n, c -> n * 10 + when (c) { in '0'..'9' -> c - '0'; in '\u0660'..'\u0669' -> c - '\u0660'; in '\u06F0'..'\u06F9' -> c - '\u06F0'; in '\u0966'..'\u096F' -> c - '\u0966'; else -> c - '\u1040' } }

/** A novel's words that are to be written some way, ready to be found in its text. */
class Glossary(terms: List<Term>) {
    private val by = terms.filter { it.word.isNotBlank() && (it.way == TermWay.Keep || it.way == TermWay.Say && it.said.isNotBlank()) }.sortedByDescending { it.word.length }.groupBy { it.word[0].lowercaseChar() }
    val empty get() = by.isEmpty()

    /** [term] in a text: where, and an English plural's ending it has there. */
    class Hit(val from: Int, val to: Int, val term: Term, val ending: String)

    /** Where its words are in [text], the longest first ("Star Stream" before "Star"). One with a capital is only found with it: Will isn't "will". */
    fun hits(text: String): List<Hit> {
        if (by.isEmpty()) return emptyList()
        val out = ArrayList<Hit>(); var i = 0
        while (i < text.length) {
            val hit = by[text[i].lowercaseChar()]?.firstNotNullOfOrNull { t -> at(text, i, t) }
            if (hit != null) { out += hit; i = hit.to } else i++
        }
        return out
    }
    private fun at(text: String, i: Int, t: Term): Hit? {
        val w = t.word
        if (!text.regionMatches(i, w, 0, w.length, ignoreCase = true) || w.indices.any { w[it].isUpperCase() && !text[i + it].isUpperCase() }) return null
        if (i > 0 && wordy(text[i]) && wordy(text[i - 1])) return null
        fun ends(e: Int) = e == text.length || !wordy(text[e - 1]) || !wordy(text[e])
        val e = i + w.length
        if (ends(e)) return Hit(i, e, t, "")
        // One of them, or several: "Constellations".
        if (w.length < 4 || w.last().lowercaseChar() !in 'a'..'z') return null
        val more = listOf("s", "es").firstOrNull { text.startsWith(it, e) && ends(e + it.length) } ?: return null
        return Hit(i, e + more.length, t, more)
    }
    fun isIn(texts: List<String>) = !empty && texts.any { hits(it).isNotEmpty() }
    /** What it does to [text]'s translation, to tell one made so from another: empty where nothing. */
    fun sign(text: String) = hits(text).map { it.term.word + "\n" + it.term.way + it.term.said }.distinct().sorted().let { if (it.isEmpty()) "" else md5(it.joinToString("\n\n")).take(8) }
    private fun Hit.outcome(text: String) = if (term.way == TermWay.Keep) text.substring(from, to) else term.said

    /** [text] with its words changed on the page itself, untranslated. */
    fun swapped(text: String): String {
        val h = hits(text).filter { it.term.way == TermWay.Say }
        return if (h.isEmpty()) text else put(text, h) { it.term.said + it.ending }
    }
    private fun put(text: String, h: List<Hit>, with: (Hit) -> String) = buildString { var i = 0; for (x in h) { append(text, i, x.from); append(with(x)); i = x.to }; append(text, i, text.length) }

    /** A text to be translated with its words as marks ([sent]), and what each mark becomes; [plain], with the words themselves put in. */
    class Marked(val sent: String, val outs: List<String>, val plain: String) {
        /** [said], its marks made words again; null where one of them didn't come back. */
        fun back(said: String): String? {
            if (outs.isEmpty()) return said
            val seen = HashSet<Int>()
            val out = marks.replace(said) { m -> val n = numberOf(m.groupValues[1]); outs.getOrNull(n - 1)?.also { seen += n } ?: m.value }
            return out.takeIf { seen.size == outs.size }
        }
    }
    fun marked(text: String): Marked {
        val h = hits(text); if (h.isEmpty()) return Marked(text, emptyList(), text)
        val outs = h.map { it.outcome(text) }.distinct()
        return Marked(put(text, h) { markOf(outs.indexOf(it.outcome(text)) + 1) }, outs, put(text, h) { it.outcome(text) })
    }
    /** What an AI is told of its words that are in [texts]. */
    fun told(texts: List<String>): String {
        val pairs = texts.flatMap { t -> hits(t).map { it.term.word to it.outcome(t).let { o -> if (it.term.way == TermWay.Keep) it.term.word else o } } }.distinct().take(120)
        return if (pairs.isEmpty()) "" else "These words are always written so in the translation: " + pairs.joinToString("; ") { (a, b) -> "\"$a\" as \"$b\"" }
    }
    /** [said], the translation of [text], without the words put in it by this: what is left is the translator's own. */
    fun without(text: String, said: String) = marked(text).outs.fold(said) { s, o -> s.replace(o, "") }
}

/**
 * [texts] translated as [translateAll] does, [glossary]'s words written as it says. Google and a model on this device get them as
 * marks to put in place; one's own AI is told of them, which leaves it the grammar around them, and asked again with marks for
 * those it forgot. Where a mark is lost, the words themselves are put in and that text asked once more.
 */
internal suspend fun translateWith(platform: Platform, glossary: Glossary?, texts: List<String>, to: String, from: String?, missed: (Int) -> Unit = {}, sofar: (List<String>) -> Unit = {}, google: Boolean = false): List<String>? {
    if (glossary == null || !glossary.isIn(texts)) return translateAll(platform, texts, to, from, missed = missed, sofar = sofar, google = google)
    val flat = texts.map { it.replace('\n', ' ').trim() }; val m = flat.map(glossary::marked)
    val ai = if (google) null else ownAi()
    val told = if (ai != null && !ai.onDevice) glossary.told(flat) else ""
    val out: MutableList<String>; val lost: List<Int>
    if (told.isNotEmpty()) {
        val got = translateAll(platform, flat, to, from, missed = missed, sofar = sofar, told = told) ?: return null
        out = got.toMutableList()
        val forgot = got.indices.filter { i -> got[i] != flat[i] && m[i].outs.any { !got[i].contains(it, ignoreCase = true) } }
        val again = if (forgot.isEmpty()) null else translateAll(platform, forgot.map { m[it].sent }, to, from)
        again?.forEachIndexed { k, s -> val i = forgot[k]; if (s != m[i].sent) m[i].back(s)?.let { out[i] = it } }
        lost = emptyList()
    } else {
        fun read(i: Int, s: String) = if (s == m[i].sent) flat[i] else m[i].back(s)
        val got = translateAll(platform, m.map { it.sent }, to, from, missed = missed, google = google, sofar = { all -> sofar(all.mapIndexed { i, s -> read(i, s) ?: flat[i] }) }) ?: return null
        lost = got.indices.filter { read(it, got[it]) == null }
        out = got.mapIndexed { i, s -> read(i, s) ?: marks.replace(s) { x -> m[i].outs.getOrNull(numberOf(x.groupValues[1]) - 1) ?: x.value } }.toMutableList()
    }
    if (lost.isNotEmpty()) translateAll(platform, lost.map { m[it].plain }, to, from, google = google)?.forEachIndexed { k, s -> val i = lost[k]; if (s != m[i].plain) out[i] = s }
    return out
}

/** A novel's page with its glossary's words on it, where they are in it. */
internal fun Glossary.swapped(all: List<Passage>): List<Passage> = all.map { p -> if (p is Passage.Text) swapped(p.text).let { if (it == p.text) p else p.copy(text = it) } else p }
