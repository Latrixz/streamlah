package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlin.math.abs

/**
 * Translation as one reads: a novel's chapter, and the words on a manga's pages, with Google's free translator (the one
 * its web page uses: no key, no account, nothing to pay). Only words are sent: of a manga page, what this device read off
 * it ([Platform.pageWords]); the page itself stays here. What it says is drawn over the page as it is shown
 * ([Lettered], drawn by the reader), in boxes the colour around the words ([Platform.pageGrounds]).
 */

/**
 * Words on a page, read on the device: where they are (in the picture's pixels), what they say, and in how many lines.
 * Not [sure] where they were read roughly (a Mac's quick reading, its careful one failing): shown, not kept as the page's.
 */
class PageWords(val x: Int, val y: Int, val w: Int, val h: Int, val text: String, val lines: Int, val sure: Boolean = true)

/** A line of words read off a page, in pixels from its top left. */
class PageLine(val x: Double, val y: Double, val w: Double, val h: Double, val text: String)

/**
 * [lines] as the blocks they make, one a balloon: one under another, overlapping across and close down (a little further where
 * they are as tall as each other and one is over the middle of the other, as a balloon's are). Joined with spaces where the
 * language is [spaced] (not Japanese or Chinese), a word broken over two lines made whole ([joinedLines]); a block without a
 * letter in it (a number, a mark) left out. Lines written down the page (Chinese, Japanese) are columns: side by side they are
 * one balloon, read from the right ([columnBlocks]).
 */
fun pageBlocks(lines: List<PageLine>, spaced: Boolean): List<PageWords> {
    class Block(var x: Double, var y: Double, var r: Double, var b: Double, val lines: MutableList<PageLine>)
    val blocks = ArrayList<Block>()
    val columns = if (spaced) emptyList() else lines.filter { it.h > it.w * 1.8 && it.text.length > 1 }
    for (l in (if (columns.isEmpty()) lines else lines - columns.toSet()).sortedBy { it.y }) {
        val k = blocks.lastOrNull { k ->
            val last = k.lines.last()
            val gap = l.y - k.b; val lh = last.h
            val across = minOf(k.r, l.x + l.w) - maxOf(k.x, l.x)
            val alike = maxOf(lh, l.h) < minOf(lh, l.h) * 1.5 && abs((l.x + l.w / 2) - (last.x + last.w / 2)) < maxOf(l.w, last.w) * 0.2
            gap < (if (alike) maxOf(lh, l.h) * 1.15 else lh * 0.9) && gap > -lh * 0.5 && across > minOf(l.w, k.r - k.x) * 0.3
        }
        if (k != null) { k.x = minOf(k.x, l.x); k.r = maxOf(k.r, l.x + l.w); k.b = maxOf(k.b, l.y + l.h); k.lines += l }
        else blocks += Block(l.x, l.y, l.x + l.w, l.y + l.h, mutableListOf(l))
    }
    return blocks.mapNotNull { k ->
        val text = if (spaced) joinedLines(k.lines.map { it.text }) else k.lines.joinToString("") { it.text }
        if (text.none { it.isLetter() }) null else PageWords(k.x.toInt(), k.y.toInt(), (k.r - k.x).toInt(), (k.b - k.y).toInt(), text, k.lines.size)
    } + columnBlocks(columns)
}

/** [columns] written down the page as balloons: each beside the last, to its left, close to it and level with it. */
private fun columnBlocks(columns: List<PageLine>): List<PageWords> {
    val balloons = ArrayList<MutableList<PageLine>>()
    for (c in columns.sortedByDescending { it.x + it.w }) {
        val at = balloons.firstOrNull { b ->
            val last = b.last(); val gap = last.x - (c.x + c.w); val wide = maxOf(last.w, c.w)
            val level = minOf(last.y + last.h, c.y + c.h) - maxOf(last.y, c.y)
            gap < wide * 0.9 && gap > -wide * 0.5 && level > minOf(last.h, c.h) * 0.5
        }
        if (at != null) at += c else balloons += mutableListOf(c)
    }
    return balloons.mapNotNull { b ->
        val text = b.joinToString("") { it.text }
        val x = b.minOf { it.x }; val y = b.minOf { it.y }
        if (text.none { it.isLetter() }) null
        else PageWords(x.toInt(), y.toInt(), (b.maxOf { it.x + it.w } - x).toInt(), (b.maxOf { it.y + it.h } - y).toInt(), text, b.size)
    }
}

/**
 * A balloon's [lines] as one: a word broken over two of them ("GUARD-", "IAN") whole again, as it was translated in halves. Only
 * where letters are on both sides and both lines are written alike: a stutter ("W-", "WHAT") and a word cut short keep their dash.
 */
internal fun joinedLines(lines: List<String>): String {
    val b = StringBuilder()
    for (l in lines) {
        val s = l.trim()
        if (s.isEmpty()) continue
        if (b.isEmpty()) { b.append(s); continue }
        val before = b.toString().trimEnd('-', '\u2010', '\u00AD')
        val head = before.takeLastWhile(Char::isLetter); val next = s.takeWhile(Char::isLetter)
        val word = head.lowercase()
        val dash = b.length - before.length == 1 && head.length >= 2 && next.isNotEmpty() && head.last().isUpperCase() == next.first().isUpperCase()
        when {
            // Broken off, or said again: not one word.
            !dash || next.startsWith(head, true) || word in leftHanging || before.dropLast(head.length).lastOrNull().let { it == '\'' || it == '’' } -> b.append(' ')
            // Two words joined by a dash, which a line ended at.
            word in joinedByDash -> {}
            else -> b.setLength(before.length)
        }
        b.append(s)
    }
    return b.toString()
}

/** English words a sentence breaks off at ("WHAT THE-"), rather than the first half of one. */
private val leftHanging = setOf("the", "you", "what", "but", "and", "that", "this", "wait", "was", "they", "your", "is", "it", "he", "she", "we", "if", "to", "of", "my", "no", "are", "can", "how", "why", "who")
/** English words that are joined to the next by a dash ("SELF-CONTROL"). */
private val joinedByDash = setOf("self", "well", "ex", "half", "all", "high", "low", "first", "second", "third", "left", "right", "so", "non", "anti", "long", "short", "old", "good", "full", "one", "two", "three", "ten", "cold", "hot", "mid", "semi", "ultra", "great", "mother", "father", "sister", "brother", "son", "daughter")

/**
 * A comic's lettering, all in capitals, as it would be written ("GET OUT OF MY WAY." → "Get out of my way."): given capitals,
 * Google (and small models) take the words one by one, or for names, and answer in capitals. A few letters without a vowel (TV,
 * HP) and what has a digit in it stay as they are; so does what isn't all in capitals, and letters that have none (Korean).
 * [from] is the source's language, where it is known.
 */
internal fun calmed(text: String, from: String?): String {
    val up = text.count(Char::isUpperCase); val low = text.count(Char::isLowerCase)
    if (up < 2 || low * 6 > up || up * 2 <= text.count(Char::isLetter)) return text
    val lang = from?.lowercase()?.substringBefore('-')?.substringBefore('_')
    val turkish = lang == "tr" || lang == "az"
    fun low(c: Char) = if (turkish && c == 'I') 'ı' else if (turkish && c == 'İ') 'i' else c.lowercaseChar()
    val out = StringBuilder()
    var starts = true
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (!c.isLetterOrDigit()) {
            if (c in ".!?…。！？¿¡") starts = true
            out.append(c); i++; continue
        }
        var end = i + 1
        while (end < text.length && (text[end].isLetterOrDigit() || (text[end] in "'’" && end + 1 < text.length && text[end + 1].isLetter()))) end++
        val word = text.substring(i, end)
        val short = word.length in 2..4 && word.all { it in 'A'..'Z' && it !in "AEIOUY" }
        val me = (lang == null || lang == "en" || lang !in noI) && (word == "I" || word.startsWith("I'") || word.startsWith("I’"))
        when {
            short || word.any(Char::isDigit) -> out.append(word)
            starts || me -> { out.append(word[0]); for (k in 1 until word.length) out.append(low(word[k])) }
            else -> for (w in word) out.append(low(w))
        }
        starts = false; i = end
    }
    return out.toString()
}
/** Where "I" alone is a word like any other ("and", "the"), not oneself. */
private val noI = setOf("it", "pl", "cs", "sk", "hr", "sl", "ca", "vi", "sv", "da", "no", "ro", "tr", "az")

/**
 * [l], read off a piece of a page from [top] to [bottom], runs into where the piece was cut: half a line, read as other words. It is
 * whole in the piece it overlaps. One too tall for that (a sound drawn large) isn't said to be; nor are lines at the page's own
 * ends (its height [h]).
 */
internal fun cutOff(l: PageLine, top: Int, bottom: Int, h: Int, w: Int): Boolean {
    if (l.h > pieceOverlap(w) / 2) return false
    val edge = maxOf(4.0, l.h * 0.2)
    return (top > 0 && l.y < top + edge) || (bottom < h && l.y + l.h > bottom - edge)
}

/**
 * The lines read off a page [w] by [h] in overlapping pieces ([pagePieces]), each once: one a piece's end cut through ([cutOff]) only
 * where no other piece read anything in its place, as it is mostly half a line taken for other words.
 */
class PieceLines(private val w: Int, private val h: Int) {
    private val whole = ArrayList<PageLine>(); private val cut = ArrayList<PageLine>()
    fun add(l: PageLine, top: Int, bottom: Int) { if (cutOff(l, top, bottom, h, w)) cut += l else if (!readTwice(l, whole)) whole += l }
    fun all(): List<PageLine> {
        val out = ArrayList(whole)
        for (l in cut) if (out.none { o -> minOf(o.x + o.w, l.x + l.w) > maxOf(o.x, l.x) && minOf(o.y + o.h, l.y + l.h) > maxOf(o.y, l.y) }) out += l
        return out
    }
}

/**
 * A sound drawn into the picture, large and by itself ("CLASH" across half the page): left as it is, as a box over it would hide
 * the drawing. Of Latin letters only, one word, taller than a quarter of the page's width [w] and than any lettering.
 */
internal fun drawnSound(b: PageWords, w: Int) = b.lines == 1 && b.h > maxOf(w / 4, 100) && ' ' !in b.text.trim() && b.text.none { it.isLetter() && it.code >= 0x250 }

/**
 * Pieces a tall page is read in, top and bottom, overlapping: a webtoon slice's words not shrunk to nothing. Only those
 * of [rows] where it is read a band at a time ([readBands]).
 */
fun pagePieces(w: Int, h: Int, rows: IntRange? = null): List<Pair<Int, Int>> {
    val step = pieceStep(w); val overlap = pieceOverlap(w)
    val out = ArrayList<Pair<Int, Int>>()
    val end = minOf(h, rows?.let { it.last + 1 } ?: h)
    var top = rows?.first?.coerceIn(0, h) ?: 0
    while (top < end) { val bottom = minOf(end, top + step); out += top to bottom; if (bottom >= end) break; top = bottom - overlap }
    return out
}

private fun pieceStep(w: Int) = maxOf(1200, (w * 1.5).toInt())
/** How much of a piece the next one has again. */
private fun pieceOverlap(w: Int) = minOf(pieceStep(w) / 4, 400)

/** [l] read again where pieces overlap: its middle inside one already read. */
fun readTwice(l: PageLine, had: List<PageLine>): Boolean {
    val cx = l.x + l.w / 2; val cy = l.y + l.h / 2
    return had.any { cx >= it.x && cx <= it.x + it.w && cy >= it.y && cy <= it.y + it.h }
}

/** What can be translated into: the app's languages, and a few more that the app isn't in (Bengali, as someone asked), by their own names. */
val translateLanguages: Map<String, String> = appLanguages + linkedMapOf("bn" to "বাংলা")

/** A source's language ([from], "zh-hant") is the one translated into ([to], an app language's code, "zh-Hant"). */
internal fun sameLanguage(from: String?, to: String): Boolean {
    val f = from?.lowercase() ?: return false
    return googleFrom(f) == googleCode(to) || (to != "zh" && f.substringBefore('-').substringBefore('_') == to.lowercase())
}

/** Whether [c] is written in the script of language [lang] (its code); null where its script isn't known here. */
internal fun inScriptOf(lang: String, c: Char): Boolean? {
    val n = c.code
    return when (lang.lowercase().substringBefore('-').substringBefore('_')) {
        "ar", "fa", "ur", "ps", "ckb" -> n in 0x0600..0x06FF || n in 0x0750..0x077F || n in 0xFB50..0xFDFF || n in 0xFE70..0xFEFF
        "ru", "uk", "bg", "be", "kk", "mn", "sr", "mk" -> n in 0x0400..0x04FF
        "ko" -> n in 0xAC00..0xD7AF || n in 0x1100..0x11FF || n in 0x3130..0x318F
        "ja" -> n in 0x3040..0x30FF || n in 0x4E00..0x9FFF || n in 0x3400..0x4DBF
        "zh" -> n in 0x4E00..0x9FFF || n in 0x3400..0x4DBF
        "th" -> n in 0x0E00..0x0E7F
        "my" -> n in 0x1000..0x109F || n in 0xAA60..0xAA7F
        "hi", "mr", "ne" -> n in 0x0900..0x097F
        "ta" -> n in 0x0B80..0x0BFF
        "bn" -> n in 0x0980..0x09FF
        "he", "iw" -> n in 0x0590..0x05FF
        "el" -> n in 0x0370..0x03FF
        "en", "es", "fr", "de", "pt", "it", "id", "ms", "fil", "tl", "vi", "tr", "pl", "nl", "ro", "cs", "sv", "da", "no", "nb", "fi", "hu" ->
            c in 'a'..'z' || c in 'A'..'Z' || n in 0x00C0..0x024F || n in 0x1E00..0x1EFF
        else -> null
    }
}

/**
 * The language a text is said to be in ([from], its source's), or null (Google tells it) where most of its letters aren't written
 * as that language is: an Arabic site's chapter left in English, told to Google as Arabic, came back as it was, but for its
 * Arabic title (Telegram, 2026-12-18). A language whose script isn't known here stays as said.
 */
internal fun fromAsWritten(from: String?, texts: List<String>): String? {
    if (from == null) return null
    var all = 0; var its = 0
    for (t in texts) for (c in t) if (c.isLetter()) {
        val fits = inScriptOf(from, c) ?: return from
        all++; if (fits) its++
    }
    return if (all == 0 || its * 2 >= all) from else null
}

/** The language translated into: the one chosen, else the app's. */
fun translateTarget(p: Prefs) = p.translateTo.takeIf { it in translateLanguages } ?: Lang.code

/** An app language's code as Google's translator knows it. */
internal fun googleCode(lang: String) = when (lang) { "zh" -> "zh-CN"; "zh-Hant" -> "zh-TW"; "fil" -> "tl"; else -> lang }

/** A source's language as Google's knows it, or "auto" where it isn't one language. */
internal fun googleFrom(lang: String?) = when (val l = lang?.lowercase()) { null, "", "all", "multi", "other", "und" -> "auto"; "zh-hant", "zh-tw", "zh-hk" -> "zh-TW"; "zh", "zh-hans", "zh-cn" -> "zh-CN"; else -> l.substringBefore('-') }

private const val GOOGLE = "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t"
/** As much as one question carries: Google's answers a few thousand letters at a time. */
private const val CHUNK = 3800
private val lax = Json { ignoreUnknownKeys = true; isLenient = true }

private fun form(s: String) = buildString {
    for (b in s.encodeToByteArray()) {
        val c = b.toInt() and 0xFF
        if (c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code || c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code) append(c.toChar())
        else { append('%'); append("0123456789ABCDEF"[c shr 4]); append("0123456789ABCDEF"[c and 15]) }
    }
}

/** One question: [text] (lines kept apart) into [to]. Its pieces put together again; null where it didn't answer. */
internal suspend fun googleOnce(platform: Platform, text: String, from: String, to: String): String? {
    val a = platform.send("$GOOGLE&sl=$from&tl=$to", mapOf("Content-Type" to "application/x-www-form-urlencoded;charset=utf-8"), "q=" + form(text), "POST")
    if (!a.ok) { platform.note("translate: Google said ${a.code}"); return null }
    return parseGoogle(a.text)
}

/**
 * How each of [texts] sounds, in Latin letters, as Google Translate spells it ([from]: its code; all in that one language). A "|" goes
 * between them: Japanese comes back with its line breaks gone. Empty lines where it has nothing to say; null where it couldn't be asked.
 */
internal suspend fun googleLetters(platform: Platform, texts: List<String>, from: String): List<String>? {
    val a = platform.send("${GOOGLE.removeSuffix("t")}rm&sl=$from&tl=en", mapOf("Content-Type" to "application/x-www-form-urlencoded;charset=utf-8"), "q=" + form(texts.joinToString("\n|\n") { it.replace('|', ' ') }), "POST")
    if (!a.ok) { platform.note("letters: Google said ${a.code}"); return null }
    val got = parseLetters(a.text) ?: return null
    return if (got.size == texts.size) got else if (got.all { it.isEmpty() }) texts.map { "" } else { platform.note("letters: ${texts.size} lines of $from came back as ${got.size}"); texts.map { "" } }
}

/** [[[null,null,null,"romanized"]],…]: the letters alone, a line each; nothing where it has none. */
internal fun parseLetters(text: String): List<String>? = runCatching {
    val parts = lax.parseToJsonElement(text).jsonArray[0] as? JsonArray ?: return listOf("")
    parts.joinToString("") { ((it as? JsonArray)?.getOrNull(3) as? JsonPrimitive)?.contentOrNull.orEmpty() }.split('|').map { it.trim() }
}.getOrNull()

/** Google's other free address (its Chrome extension's), asked where the first turns one away: each text a q of its own, answered in turn. */
private const val GOOGLE_MANY = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex"

internal suspend fun googleMany(platform: Platform, texts: List<String>, from: String, to: String): List<String>? {
    val a = platform.send("$GOOGLE_MANY&sl=$from&tl=$to", mapOf("Content-Type" to "application/x-www-form-urlencoded;charset=utf-8"), texts.joinToString("&") { "q=" + form(it) }, "POST")
    if (!a.ok) { platform.note("translate: Google (extension) said ${a.code}"); return null }
    return parseMany(a.text)?.takeIf { it.size == texts.size } ?: run { platform.note("translate: Google (extension) answered ${a.text.take(200)}"); null }
}

/** ["translated",…] where the language was given, [["translated","en"],…] where Google told it. */
internal fun parseMany(text: String): List<String>? = runCatching {
    lax.parseToJsonElement(text).jsonArray.map { e -> ((e as? JsonArray)?.getOrNull(0) ?: e).let { (it as JsonPrimitive).content } }
}.getOrNull()

/** [[["translated","original",…],…],null,"ko",…]: the translated pieces in turn. */
internal fun parseGoogle(text: String): String? = runCatching {
    val parts = lax.parseToJsonElement(text).jsonArray[0] as? JsonArray ?: return null
    parts.joinToString("") { ((it as? JsonArray)?.getOrNull(0) as? JsonPrimitive)?.content.orEmpty() }
}.getOrNull()

/**
 * Each of [texts] into [to] (an app language's code), from [from] (a source's; null is told apart by Google). As few
 * questions as fit, a line each: where the lines that come back aren't as many, each is asked on its own. A text that
 * can't be translated comes back as it was; null where none could (no connection).
 */
suspend fun translateAll(platform: Platform, texts: List<String>, to: String, from: String? = null, progress: (Float) -> Unit = {}, missed: (Int) -> Unit = {},
                         sofar: (List<String>) -> Unit = {}, google: Boolean = false, /** What one's own AI is told besides, of these alone. */ told: String = ""): List<String>? {
    if (texts.isEmpty()) return texts
    // The person's own AI, where they chose it: it alone, as they chose it rather than Google ([google]: Google this once).
    if (!google) ownAi()?.let { return aiAll(platform, if (told.isEmpty()) it else it.copy(told = listOf(it.told, told).filter(String::isNotBlank).joinToString(". ")), texts, to, from, progress, missed, sofar) }
    val tl = googleCode(to); val sl = googleFrom(from)
    val flat = texts.map { it.replace('\n', ' ').trim() }
    val out = flat.toMutableList()
    // In pieces of up to CHUNK letters, a few asked at once (a film's subtitles are a hundred pieces).
    val parts = ArrayList<IntRange>()
    var i = 0
    while (i < flat.size) {
        var j = i; var size = 0
        while (j < flat.size && (j == i || size + flat[j].length + 1 <= CHUNK)) { size += flat[j].length + 1; j++ }
        parts += i until j; i = j
    }
    // Two asked at once, no more: Google's free service turns away (429) one that asks too much, for a while.
    val gate = Semaphore(2)
    val count = Mutex()
    var done = 0
    var refused = false
    var left = 0
    // Each text answered on its own first (the Chrome extension's address), as they can't come back out of place. Else all as
    // lines of one, taken only where as many come back and none empty that wasn't: that one can join two lines and leave one
    // empty, as many still, putting each after on the line before.
    suspend fun apart(texts: List<String>, sl: String) =
        try { googleMany(platform, texts, sl, tl) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    suspend fun together(texts: List<String>, sl: String): List<String>? {
        val lines = try { googleOnce(platform, texts.joinToString("\n"), sl, tl) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }?.split('\n')
        return lines?.takeIf { it.size == texts.size && it.indices.none { i -> it[i].isBlank() && texts[i].isNotBlank() } }
    }
    suspend fun once(texts: List<String>) = apart(texts, sl) ?: together(texts, sl)
    suspend fun ask(texts: List<String>): List<String>? {
        for (wait in listOf(0L, 2000L, 6000L)) {
            if (refused) return null
            if (wait > 0) kotlinx.coroutines.delay(wait)
            val got = once(texts)?.toMutableList() ?: continue
            // A few that came back empty (the extension's address does, now and then, in a long list): those asked again on their
            // own, twice; any still empty stay as they were, where the whole was turned away.
            for (more in 1..2) {
                val empty = got.indices.filter { got[it].isBlank() && texts[it].isNotBlank() }
                if (empty.isEmpty()) break
                platform.note("translate: ${empty.size} came back empty, asked again: ${texts[empty[0]].take(80)}")
                once(empty.map { texts[it] })?.forEachIndexed { k, t -> if (t.isNotBlank()) got[empty[k]] = t }
            }
            val whole = got.mapIndexed { i, t -> if (t.isBlank() && texts[i].isNotBlank()) { count.withLock { left++ }; texts[i] } else t }
            // A word of a third language in it: asked at the other address, then that word alone. Only such a one: names Google
            // leaves in the source's own letters are many in a film's subtitles, and asking for each would have it turn us away.
            return mended(texts, whole, to, leaks = true, again = { together(it, sl) }, word = { apart(it, "auto") })
        }
        // Turned away three times: the rest isn't asked either.
        refused = true
        return null
    }
    val worked = coroutineScope {
        parts.map { r ->
            async {
                gate.withPermit {
                    val part = flat.subList(r.first, r.last + 1)
                    val asked = part.indices.filter { part[it].any(Char::isLetter) }
                    var any = false
                    if (asked.isNotEmpty() && !refused) {
                        val lines = ask(asked.map { part[it] })
                        if (lines != null) { any = true; asked.forEachIndexed { k, at -> out[r.first + at] = lines[k].trim() } }
                        else count.withLock { left += asked.size }
                    }
                    count.withLock { done++; progress(done.toFloat() / parts.size) }
                    any
                }
            }
        }.awaitAll().any { it }
    }
    if (refused) return null
    if (left > 0) missed(left)
    return if (worked || flat.none { t -> t.any(Char::isLetter) }) out else null
}

/** Which translates now, as translations are told apart by it: "" Google, else the person's own AI and model. */
fun translatorMark() = ownAi()?.let { ".ai" + md5(it.address + "|" + it.model).take(6) + it.style.key + (if (it.told.isBlank()) "" else "." + md5(it.told).take(6)) } ?: ""

/** Chapters translated, by chapter, language and translator: going back to one doesn't ask again. */
private val chapters = LinkedHashMap<String, Pair<List<Passage>, List<String>>>()

/**
 * A chapter translated, kept on this device (novel-N.json, [MOST_CHAPTERS] at most, the oldest giving way): read again after
 * the app is opened again, it isn't asked again (a person's own AI may be paid by the word). Told apart by its chapter, its words,
 * the language and the translator.
 */
@kotlinx.serialization.Serializable
data class KeptChapter(val id: String, val slot: Int, val at: Long, /** Its paragraphs with words of the novel's glossary, and how those were then ([Glossary.sign]): changed, they alone are asked again. */ val terms: Map<Int, String> = emptyMap())
private const val MOST_CHAPTERS = 200
private val chaptersLock = Mutex()
private var chaptersKept: MutableList<KeptChapter>? = null
private suspend fun chaptersKept(platform: Platform) = chaptersKept ?: (
    platform.read("novels.json")?.let { runCatching { lax.decodeFromString<List<KeptChapter>>(it) }.getOrNull() }.orEmpty().toMutableList()
).also { chaptersKept = it }

/**
 * Whether a chapter kept as translated has paragraphs still as they were: kept so before a partly translated chapter was
 * told apart (1.3.0's own AI, busy, left most of a chapter in English and kept it); a long one the same isn't a name.
 */
internal fun leftOver(words: List<String>, said: List<String>) =
    words.indices.any { i -> words[i].length >= 60 && ' ' in words[i] && said.getOrNull(i) == words[i].replace('\n', ' ').trim() }

/** Whether one kept as translated has a word of a third language in it, from before those were asked again ([mended]). */
internal fun slipped(words: List<String>, said: List<String>, to: String) =
    words.indices.any { i -> astray(words[i].replace('\n', ' ').trim(), said[i], to, leaks = true).isNotEmpty() }

/**
 * A novel's chapter into [to]: its words, paragraph by paragraph; its pictures as they are. Null where it couldn't be translated.
 * Where some paragraphs couldn't be (an AI busy or at its day's limit), they stay as they were, [partly] is told, and it isn't
 * kept: opened again, it is asked again.
 */
suspend fun translateChapter(platform: Platform, key: String, text: List<Passage>, to: String, from: String?, /** The novel's words, written as the person says. */ glossary: Glossary? = null,
                             sofar: (List<Passage>) -> Unit = {}, google: Boolean = false, partly: () -> Unit = {}): List<Passage>? {
    val words = text.filterIsInstance<Passage.Text>()
    val id = md5("$key|$to${if (google) "" else translatorMark()}|" + sourceOf(words.joinToString("\n") { it.text }))
    val signs = words.map { glossary?.sign(it.text).orEmpty() }
    fun put(said: List<String>): List<Passage> { var k = 0; return text.map { p -> if (p is Passage.Text) p.copy(text = said[k++]) else p } }
    val had = chapters[id]
    if (had != null && had.second == signs) return had.first
    var were = had?.second.orEmpty()
    val before = had?.first?.filterIsInstance<Passage.Text>()?.map { it.text } ?: chaptersLock.withLock { chaptersKept(platform).firstOrNull { it.id == id } }?.let { k ->
        were = words.indices.map { k.terms[it].orEmpty() }
        platform.read("novel-${k.slot}.json")?.let { runCatching { lax.decodeFromString<List<String>>(it) }.getOrNull() }?.takeIf { it.size == words.size && !leftOver(words.map { w -> w.text }, it) }
    }
    // One with a word astray is asked again; with no connection, as it was. The person's own words aren't astray, whatever they are.
    val kept = before?.takeIf { b -> !slipped(words.map { w -> w.text }, if (glossary == null || glossary.empty) b else b.mapIndexed { i, s -> glossary.without(words[i].text, s) }, to) }
    val stale = if (kept == null) emptyList() else signs.indices.filter { signs[it] != were.getOrNull(it) }
    var left = 0
    // Said as the source's language only where it is written so: a site's chapter left in another is told by Google.
    val spoken = fromAsWritten(from, words.map { it.text })
    val said = if (kept != null && stale.isEmpty()) kept
        else if (kept != null) {
            // Only the paragraphs a word changed in: the rest stays, and they are as they were until they come.
            sofar(put(kept))
            val got = translateWith(platform, glossary, stale.map { words[it].text }, to, spoken, missed = { left = it }, google = google) ?: return put(kept)
            kept.toMutableList().also { out -> stale.forEachIndexed { k, i -> if (got[k] != words[i].text.replace('\n', ' ').trim()) out[i] = got[k] } }
        }
        else translateWith(platform, glossary, words.map { it.text }, to, spoken, missed = { left = it }, sofar = { sofar(put(it)) }, google = google) ?: return before?.let(::put)
    val out = put(said)
    if (left > 0) { platform.note("translate: $left of ${words.size} paragraphs left as they were, not kept"); partly(); return out }
    chapters[id] = out to signs
    while (chapters.size > 40) chapters.remove(chapters.keys.first())
    if (kept == null || stale.isNotEmpty()) chaptersLock.withLock {
        val all = chaptersKept(platform)
        // In place of the one kept before (found first, it would be asked again each time).
        all.removeAll { it.id == id }
        val used = all.map { it.slot }.toSet()
        val slot = (0 until MOST_CHAPTERS).firstOrNull { it !in used } ?: all.minBy { it.at }.also { all.remove(it) }.slot
        platform.write("novel-$slot.json", Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(String.serializer()), said))
        all += KeptChapter(id, slot, platform.now(), signs.withIndex().filter { it.value.isNotEmpty() }.associate { it.index to it.value })
        platform.write("novels.json", Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(KeptChapter.serializer()), all))
    }
    return out
}

/** A page at a time per picture, two at once: reading words off a page is heavy. */
private val lettering = Semaphore(2)
private val pageLocks = HashMap<String, Mutex>()

/** Words read off a page: where (in its picture's pixels), what they say, in how many lines, and the colour around them. */
@kotlinx.serialization.Serializable
class WordBlock(val x: Int, val y: Int, val w: Int, val h: Int, val text: String, val lines: Int, val ground: Int)

/** A page's words, as they are kept beside it ([wordsFile]): whatever it is translated into, they aren't read again. */
@kotlinx.serialization.Serializable
class ReadPage(val w: Int, val h: Int, val blocks: List<WordBlock>, val by: Int = 0)

/** How pages are read and what they say is asked, as kept with them: one kept by an earlier way is done again, and stays as it was where that can't be. */
internal const val READ_BY = 1

/** A page [iw] by [ih] and what each of its [blocks] [said] in another language: drawn over it as it is shown. */
class Lettered(val iw: Int, val ih: Int, val blocks: List<WordBlock>, val said: List<String>, val rough: Boolean = false)

/** Where a page's words are kept, read here or [online] by Google Lens (whose may differ), in the source's language [from]. */
internal fun wordsFile(file: String, from: String?, online: Boolean) = "$file.${from?.lowercase() ?: "-"}${if (online) ".lens" else ""}.words.json"
/** Where what they say in [to] is kept, by the translator that said it, and how it was read ([READ_BY]; 0, before that was kept). */
internal fun saidFile(file: String, from: String?, to: String, online: Boolean, by: Int = READ_BY) =
    "$file.${from?.lowercase() ?: "-"}.$to${if (online) ".lens" else ""}${translatorMark()}${if (by > 0) ".$by" else ""}.said.json"

/** How tall a band of a long page is read at once ([readBands]): three of the pieces it is read in. */
internal fun bandOf(w: Int) = 3 * maxOf(1200, (w * 1.5).toInt())
/** How far up a band's bottom a balloon is left for the next band, which reads it whole: as far as pieces overlap. */
private const val BAND_EDGE = 400

/**
 * The words of a page [w] by [h] read by [read] a band at a time from its top (unless read [whole]), each band's given to [got] as it is read,
 * so the top of a long webtoon page is translated while the rest is read; a page no taller than a band and a half, at
 * once. A balloon at a band's bottom, maybe cut off, is left for the next band, which starts above it; one found again
 * where bands overlap is kept once. Null where a band couldn't be read.
 */
internal suspend fun readBands(w: Int, h: Int, whole: Boolean, read: suspend (IntRange?) -> List<PageWords>?, got: suspend (List<PageWords>) -> Unit): List<PageWords>? {
    val band = bandOf(w)
    if (whole || h <= band * 3 / 2) return read(null)?.also { got(it) }
    val kept = ArrayList<PageWords>()
    var top = 0
    while (top < h) {
        val bottom = minOf(h, top + band); val last = bottom >= h
        val found = read(top until bottom) ?: return null
        val fresh = found.filter { b -> kept.none { overlapping(it, b) } }
        // Running into the band's last rows: read again, whole, by the next one (one as tall as the band itself kept now).
        val left = if (last) emptyList() else fresh.filter { it.y + it.h > bottom - BAND_EDGE && it.y > top }
        val now = fresh - left.toSet()
        kept += now
        if (now.isNotEmpty()) got(now)
        if (last) break
        top = maxOf(top + 1, minOf(bottom - BAND_EDGE, (left.minOfOrNull { it.y } ?: bottom) - 20))
    }
    return kept
}

/**
 * [file] (a manga page's picture) with its words read here, or [online] by Google Lens ([lensWords]), and translated
 * into [to]: what is drawn over it ([Lettered]), given to [shown] a band at a time as a long page is read; with no
 * blocks where it has no words; null where it couldn't be done (this device can't read words off pictures, or there is
 * no connection). Its words are kept beside it ([wordsFile]), and what they say in [to] ([saidFile]): another language
 * asks only for that, and a page seen before is shown at once.
 */
suspend fun translatePage(platform: Platform, file: String, to: String, from: String?, online: Boolean = false, shown: (Lettered) -> Unit = {}): Lettered? {
    val key = "$file|$to|$online"
    val lock = pageLocks.getOrPut(key) { Mutex() }
    return try {
        lock.withLock { lettered(platform, file, to, from, online, shown) }
    } finally { if (!lock.isLocked) pageLocks.remove(key) }
}

private val keptJson = Json { ignoreUnknownKeys = true }

/** Pages made readable ([readablePage]): a page's path and size, and its JPEG's. */
private val readable = LinkedHashMap<String, String>()

/**
 * Where the words of the page at [file] are read from: a still AVIF (Atsumaru's pages; Witch Hat Atelier, from Discord, wasn't
 * translated there and was everywhere else) made a JPEG once, in the pages' cache, as no reader of words here takes AVIF;
 * itself otherwise, or where it can't be made one.
 */
internal suspend fun readablePage(platform: Platform, file: String): String {
    val bytes = runCatching { platform.readBytes(file) }.getOrNull() ?: return file
    val head = bytes.copyOf(minOf(bytes.size, 64))
    if (!isAvif(head) || isAvifSequence(head)) return file
    val key = "$file|${bytes.size}"
    readable[key]?.let { at -> if (runCatching { platform.readBytes(at) }.getOrNull()?.isNotEmpty() == true) return at }
    val at = platform.pagePath("words-${file.hashCode().toUInt().toString(16)}-${bytes.size}.jpg") ?: return file
    val jpeg = avifJpeg(bytes) ?: return file
    runCatching { platform.writeBytes(at, jpeg) }.getOrElse { return file }
    readable[key] = at
    if (readable.size > 64) readable.remove(readable.keys.first())
    return at
}

private suspend fun lettered(platform: Platform, file: String, to: String, from: String?, online: Boolean, shown: (Lettered) -> Unit): Lettered? {
    val wordsAt = wordsFile(file, from, online); val saidAt = saidFile(file, from, to, online)
    // Told as it would be written, not in a comic's capitals; what is kept is what the page says.
    suspend fun told(words: List<String>) = translateAll(platform, words.map { calmed(it, from) }, to, from)
    suspend fun <T> kept(path: String, read: (String) -> T): T? = runCatching { platform.readBytes(path)?.decodeToString()?.let(read) }.getOrNull()
    val page = kept(wordsAt) { keptJson.decodeFromString(ReadPage.serializer(), it) }
    // Kept by an earlier way of reading: read again. What it said is shown where that can't be (no connection).
    if (page != null && page.by < READ_BY) {
        val fresh = readAnew(platform, file, wordsAt, saidAt, from, online, ::told, shown)
        if (fresh != null && !fresh.rough) return fresh
        val said = kept(saidFile(file, from, to, online, page.by)) { keptJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(String.serializer()), it) }
        return if (said != null && said.size == page.blocks.size) Lettered(page.w, page.h, page.blocks, said).also(shown) else fresh
    }
    if (page != null) {
        val before = kept(saidAt) { keptJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(String.serializer()), it) }
            ?.takeIf { it.size == page.blocks.size }
        // With a word astray, asked again; with no connection, as it was.
        val said = before?.takeIf { !slipped(page.blocks.map { b -> b.text }, it, to) }
            ?: (if (page.blocks.isEmpty()) emptyList() else told(page.blocks.map { it.text }) ?: before ?: return null)
                .also { keep(platform, saidAt, keptJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(String.serializer()), it)) }
        return Lettered(page.w, page.h, page.blocks, said).also(shown)
    }
    return readAnew(platform, file, wordsAt, saidAt, from, online, ::told, shown)
}

/** The page's words read, a band at a time, and [told] in another language; both kept ([wordsAt], [saidAt]) where they were read carefully. */
private suspend fun readAnew(platform: Platform, file: String, wordsAt: String, saidAt: String, from: String?, online: Boolean,
                             told: suspend (List<String>) -> List<String>?, shown: (Lettered) -> Unit): Lettered? {
    // Its words kept by its own path; read off what can be read ([readablePage]).
    val plain = readablePage(platform, file)
    val (iw, ih) = pageDims(plain) ?: return null
    return lettering.withPermit {
        val blocks = ArrayList<WordBlock>(); val said = ArrayList<String>()
        // Written down the page (Japanese, traditional Chinese): read whole, its columns read as lines in their place. Lens reads them so itself.
        val down = !online && writtenDown(from)
        suspend fun found(rows: IntRange?): List<PageWords>? = withContext(Dispatchers.Default) {
            if (online) lensWords(platform, plain, from, rows) else {
                val across = platform.pageWords(plain, from, rows) ?: return@withContext null
                if (!down) across else runCatching { withVertical(platform, plain, from, across) { platform.pageWords(it, from) } }.getOrDefault(across)
            }
        }
        suspend fun read(rows: IntRange?) = found(rows)?.filter { worthSaying(it.text) && !drawnSound(it, iw) }
        var failed = false; var rough = false
        // Each band translated as the next is read: shown in turn, from the top.
        val all = coroutineScope {
            var before: kotlinx.coroutines.Job? = null
            readBands(iw, ih, down, { read(it) }) { now ->
                val after = before
                before = launch {
                    val grounds = withContext(Dispatchers.Default) { platform.pageGrounds(plain, now) }
                    val those = told(now.map { it.text })
                    after?.join()
                    if (failed || those == null) { failed = true; return@launch }
                    now.forEachIndexed { k, b -> blocks += WordBlock(b.x, b.y, b.w, b.h, b.text, b.lines, grounds?.getOrNull(k) ?: WHITE) }
                    said += those
                    if (now.any { !it.sure }) rough = true
                    shown(Lettered(iw, ih, blocks.toList(), said.toList(), rough))
                }
            }.also { before?.join() }
        } ?: return@withPermit null
        if (failed || all.size != blocks.size) return@withPermit null
        if (all.all { it.sure }) {
            keep(platform, wordsAt, keptJson.encodeToString(ReadPage.serializer(), ReadPage(iw, ih, blocks, READ_BY)))
            keep(platform, saidAt, keptJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(String.serializer()), said))
        }
        Lettered(iw, ih, blocks.toList(), said.toList(), !all.all { it.sure }).also { if (blocks.isEmpty()) shown(it) }
    }
}

private const val WHITE = -1

private suspend fun keep(platform: Platform, path: String, text: String) { runCatching { platform.writeBytes(path, text.encodeToByteArray()) } }

/** What a subtitle line says, without its styling ({\i1}, <i>, \N): what is translated. */
internal fun plainLine(s: String) = s.replace(Regex("\\{[^}]*\\}"), "").replace(Regex("<[^>]+>"), "").replace("\\N", " ").replace("\\n", " ").replace(Regex("\\s+"), " ").trim()

/** Its form, as [translateSubtitles] reads it: SubRip, WebVTT (one that lost its first line too) or ASS; null for another. */
internal fun subtitleForm(text: String) = subtitleKind(text)?.takeIf { it in setOf("srt", "vtt", "ssa") } ?: if (Regex("\\d\\d:\\d\\d\\.\\d{3}\\s*-->").containsMatchIn(text.take(4000))) "vtt" else null

/**
 * A subtitle file's words into [to], from [from] (null: told apart by Google): its times, numbers, styles and form as
 * they were, each line's text replaced (its own styling inside it gone). SubRip, WebVTT and ASS; null for another form,
 * or where nothing could be translated (no connection). The same line said again is asked once.
 */
/** Subtitles translated, by their text and language: choosing it again doesn't ask again. */
private val subtitlesDone = LinkedHashMap<Pair<Int, String>, String>()

suspend fun translateSubtitles(platform: Platform, text: String, to: String, from: String? = null, progress: (Float) -> Unit = {}): String? {
    val key = text.hashCode() to to
    subtitlesDone[key]?.let { return it }
    val kind = subtitleForm(text) ?: return null
    val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    // Each piece of text to translate: where it begins in the file, how many lines it takes, and what comes before it on its line (ASS).
    class Piece(val at: Int, val count: Int, val said: String, val head: String = "")
    val pieces = ArrayList<Piece>()
    if (kind == "ssa") {
        // Dialogue: Layer,Start,End,Style,Name,MarginL,MarginR,MarginV,Effect,Text: the text is after the ninth comma. Drawings (\p1) aren't words.
        for ((i, l) in lines.withIndex()) {
            if (!l.startsWith("Dialogue:")) continue
            var commas = 0; var k = 0
            while (k < l.length && commas < 9) { if (l[k] == ',') commas++; k++ }
            if (commas < 9 || Regex("\\\\p[1-9]").containsMatchIn(l.substring(k))) continue
            val said = plainLine(l.substring(k))
            if (said.isNotEmpty()) pieces += Piece(i, 1, said, l.substring(0, k))
        }
    } else {
        var i = 0
        while (i < lines.size) {
            if (!lines[i].contains("-->")) { i++; continue }
            var j = i + 1
            while (j < lines.size && lines[j].isNotBlank()) j++
            val said = plainLine(lines.subList(i + 1, j).joinToString(" "))
            if (j > i + 1 && said.isNotEmpty()) pieces += Piece(i + 1, j - i - 1, said)
            i = j
        }
    }
    if (pieces.isEmpty()) return null
    val unique = pieces.map { it.said }.distinct()
    val got = translateAll(platform, unique, to, from, progress) ?: return null
    val of = unique.zip(got).toMap()
    val out = lines.toMutableList<String?>()
    for (p in pieces) {
        val t = of[p.said] ?: p.said
        out[p.at] = if (kind == "ssa") p.head + t else t
        for (k in 1 until p.count) out[p.at + k] = null
    }
    return out.filterNotNull().joinToString("\n").also { subtitlesDone[key] = it; while (subtitlesDone.size > 4) subtitlesDone.remove(subtitlesDone.keys.first()) }
}

/**
 * A subtitle translated, kept on this device (translated-N.txt beside the app's data, [MOST_KEPT] at most, the oldest giving way):
 * the same subtitles in the same language aren't sent again, and the episode played again has it among its subtitles.
 * [source] tells the subtitles it was made from apart; [lang] is the language's own name, as the list shows it.
 */
@kotlinx.serialization.Serializable
data class KeptTranslation(val episode: String, val to: String, val source: String, val lang: String, val form: String, val slot: Int, val at: Long)

private const val MOST_KEPT = 40
private val keptLock = Mutex()
private var keptIndex: MutableList<KeptTranslation>? = null

/** What tells subtitles apart: their length and their hash, as the same on every device. */
internal fun sourceOf(text: String) = "${text.length}-${text.hashCode().toUInt().toString(16)}"

private suspend fun kept(platform: Platform): MutableList<KeptTranslation> = keptIndex ?: (
    platform.read("translated.json")?.let { runCatching { lax.decodeFromString<List<KeptTranslation>>(it) }.getOrNull() }.orEmpty().toMutableList()
).also { keptIndex = it }

/** [text] translated into [to] before, as it was: null where it wasn't, or its file is gone. */
suspend fun keptTranslation(platform: Platform, text: String, to: String): String? = keptLock.withLock {
    val k = kept(platform).lastOrNull { it.source == sourceOf(text) && it.to == to } ?: return null
    platform.read("translated-${k.slot}.txt")
}

/** [out], [text] translated into [to] for [episode], kept for next time. */
suspend fun keepTranslation(platform: Platform, episode: String, text: String, to: String, lang: String, form: String, out: String) = keptLock.withLock {
    val all = kept(platform)
    val source = sourceOf(text)
    all.removeAll { it.source == source && it.to == to && it.episode == episode }
    val used = all.map { it.slot }.toSet()
    val slot = (0 until MOST_KEPT).firstOrNull { it !in used } ?: all.minBy { it.at }.also { all.remove(it) }.slot
    platform.write("translated-$slot.txt", out)
    all += KeptTranslation(episode, to, source, lang, form, slot, platform.now())
    platform.write("translated.json", Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(KeptTranslation.serializer()), all))
}

/** Those kept for [episode], the latest of each language, with their words. */
suspend fun keptFor(platform: Platform, episode: String): List<Pair<KeptTranslation, String>> = keptLock.withLock {
    kept(platform).filter { it.episode == episode }.sortedByDescending { it.at }.distinctBy { it.to }
        .mapNotNull { k -> platform.read("translated-${k.slot}.txt")?.let { k to it } }
}

/** A line of a subtitle inside the video, and what it was translated to. */
@kotlinx.serialization.Serializable
data class InsideLine(val fromMs: Long, val toMs: Long, val text: String, val said: String)

/**
 * A subtitle inside the video translated as it plays, kept on this device so far as it went (inside-N.json, [MOST_INSIDE] at
 * most, the oldest giving way): [track] is the name of the one it is read from; [on] while it was shown when last left, so the
 * episode opened again has it on again.
 */
@kotlinx.serialization.Serializable
data class InsideKept(val episode: String, val to: String, val track: String, val slot: Int, val at: Long, val on: Boolean = true)

private const val MOST_INSIDE = 20
private val insideLock = Mutex()
private var insideIndex: MutableList<InsideKept>? = null

private suspend fun insideAll(platform: Platform): MutableList<InsideKept> = insideIndex ?: (
    platform.read("inside.json")?.let { runCatching { lax.decodeFromString<List<InsideKept>>(it) }.getOrNull() }.orEmpty().toMutableList()
).also { insideIndex = it }

private suspend fun insideWrite(platform: Platform, all: List<InsideKept>) =
    platform.write("inside.json", Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(InsideKept.serializer()), all))

/** The one inside [episode] that was on when it was last left: the language and the subtitle it is read from. Null for none. */
suspend fun insideOn(platform: Platform, episode: String): InsideKept? = insideLock.withLock {
    insideAll(platform).filter { it.episode == episode }.maxByOrNull { it.at }?.takeIf { it.on }
}

/** Its lines translated so far, for [episode]'s [track] into [to]. */
suspend fun insideLines(platform: Platform, episode: String, track: String, to: String): List<InsideLine> = insideLock.withLock {
    val k = insideAll(platform).firstOrNull { it.episode == episode && it.track == track && it.to == to } ?: return emptyList()
    platform.read("inside-${k.slot}.json")?.let { runCatching { lax.decodeFromString<List<InsideLine>>(it) }.getOrNull() }.orEmpty()
}

/** [lines] kept for [episode]'s [track] into [to], and whether it is on. */
suspend fun keepInside(platform: Platform, episode: String, track: String, to: String, lines: List<InsideLine>, on: Boolean) = insideLock.withLock {
    val all = insideAll(platform)
    val had = all.firstOrNull { it.episode == episode && it.track == track && it.to == to }
    if (had != null) all.remove(had)
    val used = all.map { it.slot }.toSet()
    val slot = had?.slot ?: (0 until MOST_INSIDE).firstOrNull { it !in used } ?: all.minBy { it.at }.also { all.remove(it) }.slot
    platform.write("inside-$slot.json", Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(InsideLine.serializer()), lines))
    all += InsideKept(episode, to, track, slot, platform.now(), on)
    insideWrite(platform, all)
}

/** None inside [episode] on again when it opens (another subtitle picked): its lines stay for next time. */
suspend fun insideOff(platform: Platform, episode: String) = insideLock.withLock {
    val all = insideAll(platform)
    if (all.none { it.episode == episode && it.on }) return
    for (i in all.indices) if (all[i].episode == episode) all[i] = all[i].copy(on = false)
    insideWrite(platform, all)
}

/** [ms] as SRT writes a time: 01:02:03,456. */
internal fun srtTime(ms: Long): String {
    val h = ms / 3_600_000; val m = ms / 60_000 % 60; val sec = ms / 1000 % 60; val milli = ms % 1000
    return "${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}:${sec.toString().padStart(2, '0')},${milli.toString().padStart(3, '0')}"
}

/** [cues] as an SRT file, in their order in time. */
internal fun srtOf(cues: Collection<Cue>) = cues.sortedBy { it.fromMs }.withIndex().joinToString("\n") { (i, c) -> "${i + 1}\n${srtTime(c.fromMs)} --> ${srtTime(c.toMs)}\n${c.text}\n" }

/**
 * The subtitle shown, one inside the video, translated into [to] as it plays, each line given to [show] (all so far, the app
 * draws them) while the player's own is [hidden][Player.hideSubtitles]. Two ways at once: read a few minutes ahead by a quiet
 * player ([Player.readAhead]), half a minute first and then two at a time, from wherever it is moved to; and, where that can't
 * be (a server that lets one connection play at a time), each line as the player comes to it ([Player.shownLine]), translated
 * then. Until another subtitle is picked; read whole from the start, it is kept as any translated subtitle is
 * ([keepTranslation]). False where none could be shown.
 */
suspend fun translateInside(platform: Platform, player: Player, episode: String, to: String, lang: String, show: (List<Cue>) -> Unit): Boolean = coroutineScope {
    val track = player.subtitleTracks.firstOrNull { it.on }?.id
    val named = player.subtitleTracks.firstOrNull { it.on }?.label.orEmpty()
    val said = HashMap<String, String>()
    val original = LinkedHashMap<Long, Cue>()
    val asking = HashSet<String>()
    var on = false
    var dirty = false
    fun put() { show(original.values.filter { it.text in said }.map { it.copy(text = said.getValue(it.text)) }); on = true; dirty = true }
    // What was translated of it before, on at once; what comes, kept as it comes (a few seconds apart) for next time.
    fun lines() = original.values.filter { it.text in said }.sortedBy { it.fromMs }.map { InsideLine(it.fromMs, it.toMs, it.text, said.getValue(it.text)) }
    val before = insideLines(platform, episode, named, to)
    before.forEach { said[it.text] = it.said; original[it.fromMs] = Cue(it.fromMs, it.toMs, it.text) }
    if (before.isNotEmpty()) put()
    keepInside(platform, episode, named, to, lines(), true); dirty = false
    launch { while (true) { delay(5000); if (dirty) { dirty = false; keepInside(platform, episode, named, to, lines(), true) } } }
    platform.note("translate: inside, subtitle $track at ${player.positionMs / 1000} s")
    val ahead = launch {
        var from = maxOf(0L, player.positionMs - 2000)
        var read = from
        var first = true
        var kept = false
        var empty = 0
        while (true) {
            val at = player.positionMs
            if (at < from - 1000 || at > read + 2000) { from = maxOf(0L, at - 2000); read = from }
            val end = player.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
            if (read >= end || read - at > 300_000) {
                if (read >= end && from == 0L && !kept) {
                    kept = true
                    val words = original.values.sortedBy { it.fromMs }
                    try { keepTranslation(platform, episode, srtOf(words), to, lang, "srt", srtOf(words.map { it.copy(text = said[it.text] ?: it.text) })) } catch (e: CancellationException) { throw e } catch (_: Throwable) {}
                }
                delay(1000); continue
            }
            val span = if (first) 30_000L else 120_000L
            // Can't be read ahead here: the lines come as it plays instead. So too where it reads slowly (it takes from what
            // plays: the sound stopped, the picture froze) or finds nothing twice over.
            val began = platform.now()
            val got = player.readAhead(read, read + span) ?: run { platform.note("translate: can't read ahead, as it plays instead"); return@launch }
            if (platform.now() - began > span / 2) { platform.note("translate: read ahead too slow, as it plays instead"); return@launch }
            empty = if (got.isEmpty()) empty + 1 else 0
            if (empty >= 2) { platform.note("translate: read ahead found none, as it plays instead"); return@launch }
            val ask = got.map { it.text }.filter { it !in said }.distinct()
            if (ask.isNotEmpty()) {
                val t = translateAll(platform, ask.map(::plainLine), to) ?: run { platform.note("translate: read ahead not translated, as it plays instead"); return@launch }
                ask.zip(t).forEach { (a, b) -> said[a] = b }
            }
            got.forEach { original[it.fromMs] = it }
            read += span; first = false
            put()
        }
    }
    // Another picked, or the stream opened again without it, for two seconds: done.
    var off = 0
    var seen = 0
    var quiet = platform.now()
    // Left (the player closed, the episode changed): what came since last kept, kept, on again next time.
    try { while (off < 13) {
        off = if (player.subtitleTracks.any { it.id == track && it.on }) 0 else off + 1
        val line = player.shownLine()
        if (line == null && platform.now() - quiet > 30_000) { quiet = platform.now(); platform.note("translate: no line on in half a minute, at ${player.positionMs / 1000} s") }
        if (line != null) quiet = platform.now()
        if (line != null && original[line.fromMs]?.text != line.text) {
            if (seen < 3) { seen++; platform.note("translate: line on at ${line.fromMs / 1000} s") }
            if (line.text in said) { original[line.fromMs] = line; put() }
            else if (asking.add(line.text)) launch {
                // Not translated (Google said no): asked again while it is on, a few seconds on; not kept untranslated.
                translateAll(platform, listOf(plainLine(line.text)), to)?.single()?.let { said[line.text] = it }
                asking.remove(line.text)
                if (line.text in said) { original[line.fromMs] = line; put() }
            }
        }
        delay(150)
    } } catch (e: CancellationException) {
        if (dirty) withContext(kotlinx.coroutines.NonCancellable) { keepInside(platform, episode, named, to, lines(), true) }
        throw e
    }
    ahead.cancel()
    coroutineContext.cancelChildren()
    // Left by another picked: not on again next time, its lines kept.
    withContext(kotlinx.coroutines.NonCancellable) { keepInside(platform, episode, named, to, lines(), false) }
    platform.note("translate: inside stopped (subtitles now ${player.subtitleTracks.firstOrNull { it.on }?.id}), ${original.size} lines")
    on
}

