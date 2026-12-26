package com.streamlah

/**
 * What an AI (a small one most of all) slips into a translation: a word of another language in the midst of it, as the Hebrew
 * "בסדר" in an Arabic sentence (Telegram, 2026-12-25), or a Chinese one left in an English novel. Found by its letters, asked
 * again, and where it still comes, that word alone is translated and put in its place ([mended]).
 */
private enum class Alphabet { Latin, Greek, Cyrillic, Armenian, Hebrew, Arabic, Devanagari, Bengali, Tamil, Indic, Thai, Lao, Burmese, Georgian, Hangul, Kana, Han }

/** The letters [c] is one of, its marks (vowel signs, points) with them; null for what all share: figures, stops, spaces, symbols. */
private fun lettersOf(c: Char): Alphabet? = when (c.code) {
    in 0x0041..0x005A, in 0x0061..0x007A, in 0x00C0..0x00D6, in 0x00D8..0x00F6, in 0x00F8..0x024F, in 0x1E00..0x1EFF -> Alphabet.Latin
    in 0x0370..0x03FF -> Alphabet.Greek
    in 0x0400..0x052F -> Alphabet.Cyrillic
    in 0x0531..0x0587 -> Alphabet.Armenian
    in 0x0591..0x05F2, in 0xFB1D..0xFB4F -> Alphabet.Hebrew
    // Not its comma, question mark and figures, which others' writing beside it may have.
    in 0x0620..0x063F, in 0x0641..0x065F, in 0x066E..0x06D3, in 0x0750..0x077F, in 0xFB50..0xFDFB, in 0xFE70..0xFEFC -> Alphabet.Arabic
    // Not the danda (0964, 0965), which Bengali ends its sentences with too.
    in 0x0900..0x0963, in 0x0971..0x097F -> Alphabet.Devanagari
    in 0x0980..0x09E3 -> Alphabet.Bengali
    in 0x0B80..0x0BD7 -> Alphabet.Tamil
    in 0x0A00..0x0B7F, in 0x0C00..0x0DFF -> Alphabet.Indic
    in 0x0E01..0x0E3A, in 0x0E40..0x0E4E -> Alphabet.Thai
    in 0x0E80..0x0EFF -> Alphabet.Lao
    // Not its figures, nor its stops (104A, 104B).
    in 0x1000..0x103F, in 0x1050..0x109F, in 0xA9E0..0xA9FE, in 0xAA60..0xAA7F -> Alphabet.Burmese
    in 0x10A0..0x10FF -> Alphabet.Georgian
    in 0xAC00..0xD7AF, in 0x1100..0x11FF, in 0x3131..0x318E -> Alphabet.Hangul
    in 0x3041..0x3096, in 0x30A1..0x30FA -> Alphabet.Kana
    in 0x4E00..0x9FFF, in 0x3400..0x4DBF, in 0xF900..0xFAFF -> Alphabet.Han
    else -> null
}

/** The letters language [to] is written in; null where they aren't known here (nothing is told astray in it then). */
private fun lettersIn(to: String): Set<Alphabet>? = when (to.lowercase().substringBefore('-').substringBefore('_')) {
    "ar", "fa", "ur" -> setOf(Alphabet.Arabic)
    "ru", "uk", "bg" -> setOf(Alphabet.Cyrillic)
    "ko" -> setOf(Alphabet.Hangul)
    "ja" -> setOf(Alphabet.Kana, Alphabet.Han)
    "zh" -> setOf(Alphabet.Han)
    "th" -> setOf(Alphabet.Thai)
    "my" -> setOf(Alphabet.Burmese)
    "hi" -> setOf(Alphabet.Devanagari)
    "bn" -> setOf(Alphabet.Bengali)
    "ta" -> setOf(Alphabet.Tamil)
    "en", "es", "fr", "de", "pt", "it", "id", "ms", "fil", "tl", "vi", "tr" -> emptySet()
    else -> null
}

/**
 * Where [said], a translation of [text] into [to], has words in letters that aren't [to]'s: Latin ones are let be (names, "OK"), and
 * so are a letter on its own (α, a face's Д), a word in brackets after its translation, and one [text] itself quotes from another
 * language. None where nothing was translated ([said] is [text]). With [leaks] only, none in [text]'s own letters either: a name left
 * as it was, not a slip.
 */
internal fun astray(text: String, said: String, to: String, leaks: Boolean = false): List<IntRange> {
    val own = lettersIn(to) ?: return emptyList()
    if (said == text) return emptyList()
    val from by lazy { text.mapNotNull(::lettersOf).groupingBy { it }.eachCount() }
    val out = ArrayList<IntRange>()
    var i = 0
    while (i < said.length) {
        val l = lettersOf(said[i])
        if (l == null || l == Alphabet.Latin || l in own) { i++; continue }
        // Japanese is written in two kinds of letters, one word often in both.
        fun same(o: Alphabet?) = o == l || (o != null && o !in own && o in cjk && l in cjk)
        var end = i + 1
        while (end < said.length) {
            if (same(lettersOf(said[end]))) end++
            else if (said[end] == ' ' && end + 1 < said.length && same(lettersOf(said[end + 1]))) end += 2
            else break
        }
        val word = said.substring(i, end)
        val alone = word.length < 2 && l != Alphabet.Han && l != Alphabet.Hangul
        val gloss = i > 0 && said[i - 1] in "(（[【"
        val theirs = from[l] ?: 0
        val quoted = word in text && theirs * 2 < from.values.sum()
        if (!alone && !gloss && !quoted && !(leaks && theirs > 0)) out += i until end
        i = end
    }
    return out
}
private val cjk = setOf(Alphabet.Kana, Alphabet.Han)

/**
 * [said], what [texts] were translated to, without words of another language in them ([astray]): those that have any are asked [again],
 * and what comes is taken where it has fewer; those still with one have it alone translated ([word], from whatever language it is) and
 * put in its place. Two questions more at most, none where nothing is astray; as it was where they aren't answered.
 */
internal suspend fun mended(texts: List<String>, said: List<String>, to: String, leaks: Boolean,
                            again: suspend (List<String>) -> List<String>?, word: suspend (List<String>) -> List<String>?): List<String> {
    if (said.size != texts.size) return said
    fun count(i: Int, s: String) = astray(texts[i], s, to, leaks).sumOf { it.last - it.first + 1 }
    val bad = said.indices.filter { count(it, said[it]) > 0 }
    if (bad.isEmpty()) return said
    val out = said.toMutableList()
    again(bad.map { texts[it] })?.takeIf { it.size == bad.size }?.forEachIndexed { k, s ->
        val i = bad[k]
        if (s.isNotBlank() && s != texts[i] && count(i, s) < count(i, out[i])) out[i] = s.trim()
    }
    val words = bad.flatMap { i -> astray(texts[i], out[i], to, leaks).map { out[i].substring(it) } }.distinct()
    if (words.isEmpty()) return out
    val told = word(words)?.takeIf { it.size == words.size } ?: return out
    val put = words.zip(told.map { it.trim().trimEnd('.', '。', '،') }).filter { (w, t) -> t.isNotBlank() && t != w && astray(w, t, to).isEmpty() }.toMap()
    for (i in bad) for (r in astray(texts[i], out[i], to, leaks).asReversed()) {
        val t = put[out[i].substring(r)] ?: continue
        out[i] = out[i].replaceRange(r, spaced(out[i], r, t, to))
    }
    return out
}

/** [t] with spaces where it would run into the words beside [r] (Chinese left in an English sentence has none around it). */
private fun spaced(s: String, r: IntRange, t: String, to: String): String {
    if (lettersIn(to).orEmpty().any { it in cjk || it == Alphabet.Thai }) return t
    val before = s.getOrNull(r.first - 1)?.isLetterOrDigit() == true; val after = s.getOrNull(r.last + 1)?.isLetterOrDigit() == true
    return (if (before) " " else "") + t + (if (after) " " else "")
}

/**
 * Whether words read off a page are any to translate: not a speck of the drawing taken for a letter (one on its own, drawn over the
 * picture as another language's), nor a stamp's or a door's number ("071F", "B2"). One letter is a word where it is said ("I...") or
 * is one by itself, as in Chinese, Japanese and Korean.
 */
internal fun worthSaying(text: String): Boolean {
    if (text.any { c -> lettersOf(c).let { it == Alphabet.Han || it == Alphabet.Hangul } || c in '\u3041'..'\u3096' }) return true
    if (text.split(' ', '\n').any { w -> val n = w.count(Char::isLetter); n >= 2 && n >= w.count(Char::isDigit) }) return true
    return text.any(Char::isLetter) && text.none(Char::isDigit) && text.any { it in "!?…！？。" || it == '.' }
}
