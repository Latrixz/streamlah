package com.streamlah

import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/*
 * Under a song's lines, smaller: how they sound, in Latin letters, and what they mean (Du5ht, Discord). Each is turned on by itself, the
 * same on every device of the profile. The letters are always Google's, asked for a language at a time, but for Punjabi, which Google
 * spells as scholars do and is spelled here; the meaning is from what translates manga, novels and subtitles. A line already in Latin
 * letters, or in the language translated into, gets nothing under it.
 */

/** What is shown under the lines of songs. */
@Serializable @Immutable data class LyricsShown(/** How a line sounds, in Latin letters. */ val latin: Boolean = false, /** What it means. */ val meaning: Boolean = false)

/** What is under each line, as many as the lines: an empty one has nothing. */
class LyricsUnder(private val platform: Platform, private val may: () -> Boolean = { false }) {
    private val files = KeptFiles(platform, "$CACHE/music-under.txt", if (platform.lowMemory) 200 else 1500)
    private val known = LinkedHashMap<String, List<String>>()
    private val one = Mutex()
    private val json = ListSerializer(String.serializer())

    /** How [lines] sound; null where that couldn't be asked. */
    suspend fun latin(lines: List<String>): List<String>? = kept("latin2", lines) { whole -> lettersOf(platform, lines) { whole(false) } }
    /** What [lines] mean in [to] (a code); null where that couldn't be asked. */
    suspend fun meaning(lines: List<String>, to: String): List<String>? = kept("said." + to + translatorMark(), lines) { whole -> meaningOf(platform, lines, to) { whole(false) } }

    /** Read from this device, else made by [make], which says where only some of it could be had: shown, but asked for again the next time. */
    private suspend fun kept(kind: String, lines: List<String>, make: suspend (whole: (Boolean) -> Unit) -> List<String>?): List<String>? {
        val name = "under-" + sha256(kind + "\n" + lines.joinToString("\n")).take(24) + ".txt"
        return one.withLock {
            known[name]?.let { return@withLock it }
            val file = "$CACHE/$name"
            val was = if (may()) runCatching { platform.read(file)?.let { Json.decodeFromString(json, it) } }.getOrNull()?.takeIf { it.size == lines.size } else null
            var all = true
            val got = was ?: try { make { all = it } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: return@withLock null
            if (all) { known[name] = got; while (known.size > 60) known.remove(known.keys.first()) }
            if (all && may()) runCatching { if (was == null) platform.write(file, Json.encodeToString(json, got)); files.touch(file) }
            got
        }
    }
    /** Clear cache. */
    suspend fun clear() { one.withLock { known.clear() }; files.clear() }
}

/** Google's code for what each of [lines] is in, by its letters; the lines by it. Those in Latin letters under "", those with no letters nowhere. */
internal fun lineTongues(lines: List<String>): Map<String, List<Int>> {
    val by = LinkedHashMap<String, MutableList<Int>>()
    lines.forEachIndexed { i, l -> scriptOf(l)?.let { by.getOrPut(it) { ArrayList() } += i } }
    return by.entries.associate { (k, at) -> codeOf(k, at.map { lines[it] }) to at }
}

/** Whether Google's letters for it can be read at all: Thai's leave out the vowels that aren't written. */
internal fun spelled(code: String) = code != "th"

/** Each of [lines] in Latin letters. */
internal suspend fun lettersOf(platform: Platform, lines: List<String>, partly: () -> Unit = {}): List<String>? {
    val out = MutableList(lines.size) { "" }; var asked = 0; var reached = 0
    for ((code, at) in lineTongues(lines)) {
        if (code.isEmpty() || !spelled(code)) continue
        // A chorus once.
        val each = at.map { lines[it].trim() }.distinct()
        val said = if (code == "pa") each.map(::indicLetters) else {
            asked++
            val got = ArrayList<String?>(); var ok = true
            for (part in inPieces(each)) { val g = spell(platform, part, code); if (g == null) { ok = false; got += part.map { null } } else got += g }
            if (ok) reached++ else if (got.any { it != null }) { reached++; partly() } else partly()
            got
        }
        val by = each.zip(said).toMap()
        for (i in at) { val line = lines[i].trim(); val t = by[line].orEmpty(); out[i] = if (t.equals(line, true)) "" else t }
    }
    return if (asked > 0 && reached == 0) null else out
}

/** As much as one question carries. */
private fun inPieces(lines: List<String>, most: Int = 2400): List<List<String>> {
    val out = ArrayList<MutableList<String>>(); var size = 0
    for (l in lines) { if (out.isEmpty() || size + l.length > most) { out += ArrayList<String>(); size = 0 }; out.last() += l; size += l.length + 3 }
    return out
}

/**
 * [lines], all in [code], as Google spells them; null where it couldn't be asked. One word of Hindi it doesn't know and it answers nothing
 * for all of them: asked again in halves, a few times at most, and a line that is left is spelled here where it can be.
 */
private suspend fun spell(platform: Platform, lines: List<String>, code: String): List<String>? {
    var left = 14
    suspend fun ask(l: List<String>): List<String>? {
        if (left-- <= 0) return l.map(::spare)
        // Kannada as Telugu, letter for letter the same: Google writes that as people do.
        val kannada = code == "kn"
        val got = googleLetters(platform, if (kannada) l.map { x -> x.map { if (it in '\u0C80'..'\u0CFF') it - 0x80 else it }.joinToString("") } else l, if (kannada) "te" else code) ?: return null
        if (got.size == l.size && got.any { it.isNotEmpty() }) return got.mapIndexed { i, t -> tidyLetters(l[i], t, code) }
        if (l.size == 1) return l.map(::spare)
        val half = l.size / 2
        return (ask(l.take(half)) ?: return null) + (ask(l.drop(half)) ?: return null)
    }
    return ask(lines)
}
/** Spelled here, where Google has nothing for a line: Hindi's own letters. */
private fun spare(line: String) = if (line.any { it in '\u0900'..'\u097F' }) indicLetters(line) else ""

/** What Google wrote for [line], as it is read: no gaps before commas, not A Capital On Each Word, Korean's syllables together. */
internal fun tidyLetters(line: String, said: String, code: String): String {
    var t = said.replace(Regex("\\s+"), " ").replace(Regex(" ([,.!?;:)…])"), "$1").replace("( ", "(").trim()
    val own = Regex("[A-Za-z']+").findAll(line).map { it.value }.toList(); val theirs = own.mapTo(HashSet()) { it.lowercase() }
    // Said one syllable at a time, an l between two vowels is their r: sa-lang, oneul-eun.
    if (code == "ko") t = t.split(' ').joinToString(" ") { w -> if (w.lowercase().trim { !it.isLetter() } in theirs) w else w.replace("-", "").replace(Regex("(?<=[aeiouwy])l(?=[aeiouwy])"), "r") }
    val words = t.split(' ').filter { w -> w.any(Char::isLetter) }
    if (words.size > 1 && words.count { it.first { c -> c.isLetter() }.isUpperCase() } * 3 >= words.size * 2) {
        t = t.lowercase(); for (w in own) if (w.any { it.isUpperCase() }) t = t.replace(Regex("(?<![\\p{L}'])" + Regex.escape(w.lowercase()) + "(?![\\p{L}'])"), w)
    }
    return t.replaceFirstChar { it.uppercase() }
}

/** What each of [lines] means in [to]; those in it already have nothing. */
internal suspend fun meaningOf(platform: Platform, lines: List<String>, to: String, partly: () -> Unit = {}): List<String>? {
    val out = MutableList(lines.size) { "" }; var asked = 0; var reached = 0
    for ((code, all) in lineTongues(lines)) {
        var from = code.ifEmpty { null }; var at = all
        if (code.isEmpty()) {
            val said = tongueOf(all.map { lines[it] }); from = said?.let(::latinCode)
            // In it, as a whole: but for the lines with none of its small words, which another language between them may be (Hindi in Latin letters among English).
            if (from != null && sameLanguage(from, to)) { at = all.filter { strange(lines[it], said!!) }; from = null }
        } else if (sameLanguage(from, to)) continue
        val each = at.map { lines[it].trim() }.distinct(); if (each.isEmpty()) continue
        asked++
        val got = translateAll(platform, each, to, from, missed = { partly() }) ?: run { partly(); null } ?: continue
        reached++
        val by = each.zip(got).toMap()
        for (i in at) { val line = lines[i].trim(); val t = by[line].orEmpty().trim(); out[i] = if (plain(t) == plain(line)) "" else t }
    }
    return if (asked > 0 && reached == 0) null else out
}
/** The words alone: one that came back the same but for a comma wasn't translated. */
private fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

private val vowels = mapOf('अ' to "", 'आ' to "aa", 'इ' to "i", 'ई' to "ee", 'उ' to "u", 'ऊ' to "oo", 'ऋ' to "ri", 'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au", 'ऑ' to "o", 'ऍ' to "e")
private val signs = mapOf('ा' to "aa", 'ि' to "i", 'ी' to "ee", 'ु' to "u", 'ू' to "oo", 'ृ' to "ri", 'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au", 'ॉ' to "o", 'ॅ' to "e")
private val sounds = mapOf('क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n", 'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "n", 'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
    'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n", 'ऩ' to "n", 'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m", 'य' to "y", 'र' to "r", 'ऱ' to "r", 'ल' to "l", 'ळ' to "l", 'ऴ' to "l", 'व' to "v",
    'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h", '\u0958' to "q", '\u0959' to "kh", '\u095A' to "gh", '\u095B' to "z", '\u095C' to "d", '\u095D' to "dh", '\u095E' to "f", '\u095F' to "y")
/** With a dot under it. */
private val dotted = mapOf('क' to "q", 'ख' to "kh", 'ग' to "gh", 'ज' to "z", 'ड' to "d", 'ढ' to "dh", 'फ' to "f", 'स' to "sh", 'ल' to "l")

/** A consonant and the vowel after it: null the one that isn't written, and may not be said. */
private class Beat(var on: String, var vowel: String?, /** Joined to the next, no vowel between. */ var joined: Boolean = false, var nose: Boolean = false, var twice: Boolean = false)

/**
 * Punjabi (Gurmukhi) or Hindi in Latin letters as people write them ("raat lammi hai yaara"). The two alphabets lie side by side, so one
 * table does for both. The vowel that isn't written is left out where it isn't said: at a word's end, and between two that are.
 */
internal fun indicLetters(line: String): String {
    val out = StringBuilder(); var beats = ArrayList<Beat>(); var twice = false; var gurmukhi = false
    fun end() {
        if (beats.isEmpty()) return
        val n = beats.size
        // ਰਹਿ, ਸ਼ਹਿਰ: the h takes the vowel before it along.
        if (gurmukhi) for (i in 1 until n) if (beats[i].on == "h" && beats[i].vowel == "i" && !beats[i].nose && beats[i - 1].vowel == null && !beats[i - 1].joined) { beats[i - 1].vowel = "e"; beats[i].joined = true }
        val kept = BooleanArray(n) { true }
        for (i in n - 1 downTo 0) { val b = beats[i]
            if (b.vowel != null || b.joined || b.nose || b.on.isEmpty() || i == 0) continue
            if (i == n - 1) { kept[i] = beats[i - 1].joined && !gurmukhi; continue }
            val next = beats[i + 1]; val before = beats[i - 1]
            kept[i] = !(!before.joined && !before.nose && kept[i - 1] && !next.joined && !next.twice && (next.vowel != null || kept[i + 1]) && next.on.isNotEmpty())
        }
        beats.forEachIndexed { i, b ->
            val last = i == n - 1
            // Doubled as it is written: kkh, but one ch, and one before another consonant (lagda).
            if (b.twice && !b.on.startsWith("ch") && b.on.isNotEmpty() && (b.vowel != null || last || kept[i])) out.append(b.on[0])
            out.append(b.on)
            if (!b.joined) out.append(b.vowel?.let { v -> when { last && v == "aa" && !b.nose -> "a"; last && v == "ee" -> "i"; last && v == "oo" -> "u"
                // Into the vowel after it: galiyaan.
                (v == "ee" || v == "i") && beats.getOrNull(i + 1)?.let { it.on.isEmpty() && it.vowel?.firstOrNull() in setOf('a', 'o', 'e') } == true -> "iy"; else -> v } } ?: if (kept[i]) "a" else "")
            if (b.nose) out.append(if (beats.getOrNull(i + 1)?.on?.firstOrNull() in setOf('m', 'b', 'p')) "m" else "n")
        }
        beats = ArrayList(); twice = false
    }
    for (raw in line) {
        if (raw in '\u0A00'..'\u0A7F') gurmukhi = true
        when (raw) { '\u0A71' -> { twice = true; continue }; '\u0A70' -> { beats.lastOrNull()?.nose = true; continue }; '\u0A72', '\u0A73' -> { beats += Beat("", null); continue }; '\u0A74' -> { end(); out.append("Ik Onkar"); continue } }
        val c = if (raw in '\u0A00'..'\u0A6F') raw - 0x100 else raw; val b = beats.lastOrNull()
        when {
            c in sounds -> { beats += Beat(sounds.getValue(c), null, twice = twice); twice = false }
            c in vowels -> beats += Beat("", vowels.getValue(c).ifEmpty { "a" })
            c in signs -> b?.vowel = signs.getValue(c)
            c == '\u093C' -> b?.let { x -> sounds.entries.firstOrNull { it.value == x.on }?.key?.let(dotted::get)?.let { x.on = it } }
            c == '\u094D' -> b?.joined = true
            c == '\u0902' || c == '\u0901' -> b?.nose = true
            c == '\u0903' -> beats += Beat("h", null)
            c == '\u093D' || c == '\u200C' || c == '\u200D' -> {}
            c == '।' || c == '॥' -> end()
            c in '\u0966'..'\u096F' -> { end(); out.append('0' + (c - '\u0966')) }
            else -> { end(); out.append(c) }
        }
    }
    end()
    return out.toString().replace("chchh", "chh").replace(Regex("\\s+"), " ").trim().replaceFirstChar { it.uppercase() }
}

/** What is under the lines on the screen now; null where that isn't shown, or hasn't come. */
@Stable internal class UnderNow { var latin by mutableStateOf<List<String>?>(null); var meaning by mutableStateOf<List<String>?>(null); var failed by mutableStateOf(false); /** Being asked for, and not at once. */ var busy by mutableStateOf(false); var tries by mutableIntStateOf(0) }

/** What goes under [l]'s lines as the person has it: asked for only while the words are on the screen. */
@Composable
internal fun underOf(l: Lyrics?): UnderNow {
    val store = LocalStore.current; val m = store.music; val shown = m.saved.under; val to = translateTarget(store.prefs); val by = translatorMark()
    val now = remember(l) { UnderNow() }
    LaunchedEffect(now, shown, to, by, now.tries) {
        now.failed = false; if (!shown.latin) now.latin = null
        now.meaning = null
        val lines = l?.lines?.map { it.second } ?: return@LaunchedEffect; var failed = false
        val slow = launch { delay(1_200); now.busy = true }
        try {
        if (shown.latin && now.latin == null) { now.latin = m.under.latin(lines); if (now.latin == null) failed = true }
        if (shown.meaning) { now.meaning = m.under.meaning(lines, to); if (now.meaning == null) failed = true }
        now.failed = failed
        } finally { slow.cancel(); now.busy = false }
    }
    return now
}

/** A song's words as the person likes them: what is under them, how large they are, when they come, and other ones. */
@Composable
internal fun BoxScope.LyricsPanel(nav: Nav?, s: Song, w: WordsNow, close: () -> Unit, move: () -> Unit, find: () -> Unit) {
    val store = LocalStore.current; val m = store.music; val t = m.tones; val shown = m.saved.under; val first = remember { FocusRequester() }
    val lines = w.lyrics?.lines?.map { it.second }.orEmpty(); val thai = remember(w.lyrics) { "th" in lineTongues(lines) }
    NowPanel(tr("Lyrics options"), close, first) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MenuCard(listOfNotNull(
                MenuRow(tr("In Latin letters"), MusicIcons.words, if (thai) tr("Not for Thai yet") else tr("Spelled out by Google Translate"), toggle = shown.latin, focus = first) { t.under { it.copy(latin = !it.latin) } },
                MenuRow(tr("Translation"), Icons.translate, translatorName(store), toggle = shown.meaning) { t.under { it.copy(meaning = !it.meaning) } },
                if (shown.meaning && nav != null) MenuRow(tr("Translate into"), null, tr("The same for manga, novels and subtitles"), value = targetName(store.prefs), opens = true) { chooseTarget(store, nav) } else null,
                if (shown.meaning && nav != null) MenuRow(tr("Translate with"), null, value = translatorName(store), opens = true) { chooseTranslator(store, nav) } else null,
            ))
            MenuCard(listOfNotNull(
                if (nav != null) MenuRow(tr("Size of the lyrics"), MusicIcons.size, tr("On this device"), value = MusicHere.NAMES[t.here.words.coerceIn(MusicHere.NAMES.indices)], opens = true) {
                    nav.sheet = Sheet(tr("Size of the lyrics"), null, MusicHere.NAMES.mapIndexed { i, n -> n to { t.here { it.copy(words = i) } } }, t.here.words) } else null,
                if (w.lyrics?.timed == true) MenuRow(tr("Earlier or later"), Icons.clock, value = shiftSaid(w.shift), opens = true, run = move) else null,
                MenuRow(tr("Change lyrics"), Icons.search, value = if (m.lyrics.from(s) == "lrclib") "LRCLIB" else null, opens = true, run = find),
            ))
        }
    }
}
